package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import dev.miniapp.catalog.firstProblem
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Runs tools for the assistant. What a tool wants to change only becomes a proposal in [WaitingChanges]. */
internal class ToolCalls(
    private val store: Store,
    private val executor: ToolExecutor,
    private val clock: Clock,
    private val newId: () -> String,
    private val isLocked: () -> Boolean,
    private val catalog: Catalog,
    private val switches: AssistantSwitches,
    private val memory: AssistantMemory,
    private val waiting: WaitingChanges,
    private val report: Report,
) {
    /** One hidden page at a time. */
    private val toolLock = Mutex()

    /** The ids of apps that were removed since the process started, for the tools that are still running. */
    private val removed = MutableStateFlow<Set<String>>(emptySet())

    /** One tool of one app. [basic] is set for the platform's own tools, which never start the app's code. */
    private class Chosen(val app: InstalledApp, val manifest: Manifest, val tool: Tool, val basic: BasicTool?) {
        val needsRead = tool.readOnly || basic?.needsRead == true
    }

    /** How things were right before the tool ran. */
    private class Before(val off: AssistantSwitches.TimesOff, val fromOutside: Boolean)

    suspend fun call(appId: String, toolName: String, arguments: JsonObject): ToolOutcome {
        val chosen = choose(appId, toolName)
        val tool = chosen.tool
        val before = allow(chosen)
        firstProblem(tool.inputSchema, arguments)?.let {
            refuse(RefusalCode.INVALID_INPUT, "${tool.label} can't use that input. $it")
        }
        val scope = AppScope(chosen.app, chosen.manifest, forAssistant = true)
        val writer = if (tool.readOnly) null else StagingWriter(
            scope,
            newId,
            clock,
            store.readOnly,
            chosen.needsRead,
            platformTool = chosen.basic != null,
        )
        val session = AppSession(scope, RecordReader(scope, store.readOnly), writer, report)
        val completed = run(chosen, session, arguments).let {
            if (before.fromOutside) it.copy(result = markedFromOutside(it.result), fromOutside = true) else it
        }
        if ((completed.result["isError"] as? JsonPrimitive)?.content == "true") {
            throw failed(chosen, before, writer?.itemExists)
        }
        val changes = writer?.staged().orEmpty()
        // An assistant reads a hidden character as a code. Written back, the code would take the character's place.
        if (changes.any { change -> codes(change.after) > codes(change.before) }) refuse(
            RefusalCode.INVALID_INPUT,
            "A text holds a code such as ⟦U+200B⟧. That only stands for a character that can't be seen, so leave it " +
                "out. Nothing was saved.",
        )
        return finish(chosen, before, completed, changes)
    }

    private suspend fun choose(appId: String, toolName: String): Chosen {
        val app = store.read { it.requireApp(appId) }
        val manifest = Manifest.parse(app.manifestText, catalog)
        val basic = manifest.basicTools.find { it.tool.name == toolName }
        val tool = basic?.tool ?: manifest.tool(toolName)
            ?: refuse(RefusalCode.TOOL_NOT_FOUND, "${app.name} has no tool called $toolName.")
        return Chosen(app, manifest, tool, basic)
    }

    /** Refuses a tool that the assistant may not use now. */
    private suspend fun allow(chosen: Chosen): Before = store.transaction { tx ->
        val app = chosen.app
        tx.requireToolAccess(app, chosen.tool, chosen.needsRead)
        val fromOutside = memory.holdsOutsideText(tx, app.appId)
        if (!chosen.tool.readOnly) {
            if (chosen.manifest.webAddresses.isNotEmpty()) throw neverChangedByAssistant(app.name)
            requireUnlocked(isLocked)
        }
        // Before the tool runs, because its answer, its error and its refusals can all hold what is saved.
        memory.noteRead(tx, app.appId)
        Before(switches.timesOff(app.appId), fromOutside)
    }

    private suspend fun run(chosen: Chosen, session: AppSession, arguments: JsonObject): ToolOutcome.Completed = try {
        if (chosen.basic != null) chosen.basic.run(session, arguments) else whileInstalled(chosen.app) {
            toolLock.withLock {
                withTimeout(Gateway.TOOL_TIMEOUT_MILLIS) {
                    ToolOutcome.Completed(executor.execute(ToolCall(session, chosen.tool, arguments, newId())))
                }
            }
        }
    } catch (e: TimeoutCancellationException) {
        throw Refusal(
            RefusalCode.TOOL_TIMED_OUT,
            "${chosen.app.name} took too long and was stopped. Nothing was saved.",
            e,
        )
    } finally {
        session.close()
    }

    /** Runs [block], but ends it as soon as [app] is removed. */
    private suspend fun <T> whileInstalled(app: InstalledApp, block: suspend () -> T): T = coroutineScope {
        val removal = launch {
            removed.first { app.appId in it }
            throw wasRemoved(app.name)
        }
        try {
            block()
        } finally {
            removal.cancel()
        }
    }

    fun removed(appId: String) = removed.update { it + appId }

    /**
     * What a tool that gave up is answered with.
     *
     * @param exists why an item could not be added or changed. It names a saved item, so it is only told if read
     * access was on until now.
     */
    private suspend fun failed(chosen: Chosen, before: Before, exists: Refusal?): Refusal {
        val app = chosen.app
        val mayTell = exists != null && store.transaction { tx ->
            tx.requireToolAccess(app, chosen.tool, chosen.needsRead)
            tx.access(app.appId).read && switches.timesOff(app.appId).read == before.off.read
        }
        if (exists != null && mayTell) return exists
        return Refusal(RefusalCode.TOOL_FAILED, "${app.name} could not finish ${chosen.tool.label}. Nothing was saved.")
    }

    /** Access may have been turned off, or the app updated, while the tool ran. So everything is checked again. */
    private suspend fun finish(
        chosen: Chosen,
        before: Before,
        completed: ToolOutcome.Completed,
        changes: List<RecordChange>,
    ): ToolOutcome = store.transaction { tx ->
        val app = chosen.app
        val tool = chosen.tool
        tx.requireToolAccess(app, tool, chosen.needsRead)
        // Once more, because the app may have got the mark while the tool ran.
        memory.noteRead(tx, app.appId)
        if (!tool.readOnly) requireUnlocked(isLocked)
        val off = switches.timesOff(app.appId)
        val interrupted = chosen.needsRead && off.read != before.off.read ||
            !tool.readOnly && off.change != before.off.change
        if (interrupted) refuse(
            RefusalCode.ASSISTANT_ACCESS_CHANGED,
            "Access to ${app.name} was turned off while this ran, so the result was dropped. Try again.",
        )
        if (changes.isEmpty()) {
            // The result is written by the app and may hold its data, even if it read none just now.
            val mayRead = tx.access(app.appId).read && off.read == before.off.read
            if (mayRead) completed else ToolOutcome.NothingToChange
        } else {
            ToolOutcome.NeedsConfirmation(waiting.add(tx, app, chosen.manifest, tool, changes))
        }
    }

    private fun codes(saved: Snapshot?) = saved?.let { CODES.findAll(it.data.toString()).count() } ?: 0
}
