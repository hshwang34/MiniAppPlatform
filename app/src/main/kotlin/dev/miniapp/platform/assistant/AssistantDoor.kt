package dev.miniapp.platform.assistant

import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorApp
import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import dev.miniapp.assistant.door.DoorTools
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.PendingChange
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.SavedChanges
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.visibleText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Where the answer to one call goes. */
interface Caller {
    /** False once the assistant's app has stopped. */
    val alive: Boolean
    fun result(result: DoorResult)
}

/**
 * What the assistant can do, and nothing more. It passes calls to the [Gateway], which keeps the rules about
 * access, limits, saving and undoing. This class saves each change at once and has the person told about it.
 *
 * What the assistant behind this door is told can leave the phone. So an app that holds private data, or may at any
 * moment, is not there for it at all: not listed, not read and not changed, whatever the person's switches say.
 *
 * @param isLocked nothing is changed on a locked phone, because nobody could see the notice.
 * @param notice shows what a request has changed so far.
 * @param undone shows what was undone through this door, because that can't be taken back.
 */
class AssistantDoor(
    private val gateway: Gateway,
    private val isLocked: () -> Boolean,
    private val notice: (requestId: String, changes: List<SavedChanges>) -> Unit,
    private val undone: (changes: List<SavedChanges>) -> Unit,
) {
    private val oneUndo = OneUndo()

    suspend fun apps(): DoorApps {
        // A hidden app is not counted among the others either. For this door it is not installed.
        val all = gateway.apps().filterNot { gateway.hiddenFromOutsideAssistant(it.appId) }
            .map { it to gateway.assistantAccess(it.appId) }
        val allowed = all.filter { (_, access) -> access.read || access.change }
        return DoorApps(
            allowed.map { (app, access) -> DoorApp(app.appId, visibleText(app.name), access.read, access.change) },
            others = all.size - allowed.size,
        )
    }

    suspend fun tools(appId: String): DoorTools {
        val access = gateway.assistantAccess(appId)
        val app = allowedApp(appId) ?: return DoorTools(JsonArray(emptyList()))
        val manifest = try {
            Manifest.parse(app.manifestText)
        } catch (_: Refusal) {
            // An update can repair it. Until then it has no tools, and the other apps keep theirs.
            return DoorTools(JsonArray(emptyList()))
        }
        val usable = manifest.offeredTools.zip(manifest.toolList()).filter { (tool, _) -> tool.allowedBy(access) }
        return DoorTools(JsonArray(usable.map { it.second }))
    }

    /** An app that the assistant may not use looks to it like one that never existed. So does one that is hidden from it. */
    private suspend fun allowedApp(appId: String): InstalledApp? {
        val app = gateway.apps().find { it.appId == appId } ?: return null
        if (gateway.hiddenFromOutsideAssistant(appId)) return null
        return app.takeIf { gateway.assistantAccess(appId).let { access -> access.read || access.change } }
    }

    private fun unknownApp() = refused("NO_SUCH_APP", "There is no such app, or the assistant may not use it.")

    /** The gateway decides again on every call. This only avoids offering what it would refuse. */
    private fun Tool.allowedBy(access: AssistantAccess) = when {
        readOnly -> access.read
        provider == ToolProvider.PLATFORM && annotations.destructive == true -> access.read && access.change
        else -> access.change
    }

    suspend fun call(requestId: String, appId: String, toolName: String, argumentsText: String, caller: Caller) =
        answer(caller) {
            try {
                run(requestId, appId, toolName, argumentsText, caller)
            } catch (e: Refusal) {
                // Never the code or the message for the person, which can reveal saved data. The words can name the
                // app, so they are dropped too if the person has turned access off in the meantime.
                if (allowedApp(appId) == null) unknownApp()
                else DoorResult(DoorStatus.REFUSED, message = e.forAssistant)
            }
        }

    /** Null when nobody is left to answer. */
    private suspend fun run(
        requestId: String, appId: String, toolName: String, argumentsText: String, caller: Caller,
    ): DoorResult? {
        val arguments = parse(argumentsText)
            ?: return refused(RefusalCode.INVALID_INPUT.name, "The input is not readable, or it is too long.")
        val app = allowedApp(appId) ?: return unknownApp()
        val reads = Manifest.parse(app.manifestText).tool(toolName)?.readOnly == true
        if (!reads && isLocked()) return locked()
        return when (val outcome = gateway.callTool(appId, toolName, arguments)) {
            is ToolOutcome.NeedsConfirmation -> save(requestId, appId, outcome.change, caller)
            else -> {
                val result = outcome.forAssistant
                // It got the mark while the tool ran. What was read stays here.
                if (gateway.hiddenFromOutsideAssistant(appId)) return unknownApp()
                if (result.toString().length > Door.MAX_TEXT) {
                    refused("RESULT_TOO_LONG", "The answer was too long. Ask for less at once.")
                } else {
                    DoorResult(DoorStatus.DONE, result)
                }
            }
        }
    }

    private suspend fun save(requestId: String, appId: String, change: PendingChange, caller: Caller): DoorResult? {
        // The phone may have been locked while the tool ran.
        val stopped = isLocked()
        if (stopped || !caller.alive) {
            gateway.cancel(change.changeId)
            return if (stopped) locked() else null
        }
        return withContext(NonCancellable) {
            try {
                gateway.confirm(change.changeId, requestId)
            } catch (e: Exception) {
                // Nobody will confirm it later, and the gateway keeps only a few that wait.
                gateway.cancel(change.changeId)
                throw e
            }
            // The person is told first, and whatever happens to the answer.
            val all = gateway.savedBy(requestId)
            notice(requestId, all)
            changed(listOf(gateway.savedAs(change.changeId)))
                .copy(notice = gateway.noticeFor(all, undoes = requestId, leavesPhone = true))
        }
    }

    suspend fun undoLast(requestId: String, caller: Caller) = answer(caller) {
        when {
            isLocked() -> locked()
            !oneUndo.allows(requestId) -> refused("ONE_UNDO", OneUndo.REASON)
            touchesHidden() -> nothingToUndo()
            else -> undo { gateway.undoLastRequest(during = requestId) }
        }
    }

    /**
     * True when the request that an undo would take back changed an app that is hidden from this door. An undo
     * changes the app again and answers with what it brought back, so it stays with the person, in Activity.
     */
    private suspend fun touchesHidden(): Boolean {
        val last = gateway.activity().firstOrNull { it.requestId != null && it.undoneAt == null }?.requestId ?: return false
        return gateway.savedBy(last).any { gateway.hiddenFromOutsideAssistant(it.appId) }
    }

    /** The gateway's own words for when there is nothing, so that this says nothing about a hidden app. */
    private fun nothingToUndo() = DoorResult(
        DoorStatus.REFUSED,
        message = "There is nothing from the last day that the assistant can undo. Older changes are in Activity.",
    )

    /** From the notice in the assistant's own window. The agent can't ask for this. */
    suspend fun undoShown(requestId: String, caller: Caller) = answer(caller) {
        when {
            isLocked() -> locked()
            touchesHidden() -> nothingToUndo()
            else -> undo { gateway.undoLastRequest(only = requestId) }
        }
    }

    private suspend fun undo(block: suspend () -> List<SavedChanges>): DoorResult = try {
        withContext(NonCancellable) {
            val changes = block()
            undone(changes)
            changed(changes).copy(notice = gateway.noticeFor(changes, undoes = null, leavesPhone = true))
        }
    } catch (e: Refusal) {
        DoorResult(DoorStatus.REFUSED, message = e.forAssistant)
    }

    private suspend fun answer(caller: Caller, block: suspend () -> DoorResult?) {
        val result = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            refused("FAILED", "Something went wrong. The person can see in Activity whether anything was saved.")
        }
        if (result != null) caller.result(result)
    }

    /** The contents only for apps that the assistant may read, and only if they fit through the door. */
    private suspend fun changed(changes: List<SavedChanges>): DoorResult {
        val full = changes.map {
            it.forAssistant(gateway.assistantAccess(it.appId).read && !gateway.hiddenFromOutsideAssistant(it.appId))
        }
        val fits = full.sumOf { it.toString().length } <= Door.MAX_TEXT
        return DoorResult(
            DoorStatus.DONE, changed = if (fits) full else changes.map { it.forAssistant(mayRead = false) },
        )
    }

    private fun locked() = refused("LOCKED", "The phone is locked, so nothing was changed.")

    private fun refused(code: String, message: String) = DoorResult(DoorStatus.REFUSED, code = code, message = message)

    private fun parse(text: String): JsonObject? {
        if (text.length > Door.MAX_TEXT || depth(text) > MAX_DEPTH) return null
        return try {
            Door.json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
    }

    /** Protects the recursive code that later walks through the input. */
    private fun depth(text: String): Int {
        var depth = 0
        var deepest = 0
        var inString = false
        var escaped = false
        for (c in text) when {
            escaped -> escaped = false
            inString && c == '\\' -> escaped = true
            c == '"' -> inString = !inString
            inString -> Unit
            c == '{' || c == '[' -> deepest = maxOf(deepest, ++depth)
            c == '}' || c == ']' -> depth--
        }
        return deepest
    }

    companion object {
        private const val MAX_DEPTH = 32
    }
}
