package dev.miniapp.platform.assistant

import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorApp
import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorNotice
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
import dev.miniapp.core.asNotice
import dev.miniapp.core.visibleText
import java.util.concurrent.atomic.AtomicReference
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
 * @param isLocked nothing is changed on a locked phone, because nobody could see the notice.
 * @param notice shows what a request has changed so far.
 * @param undone shows what was undone through this door, because that can't be taken back.
 */
class AssistantDoor(
    private val gateway: Gateway,
    private val isLocked: () -> Boolean,
    private val notice: (requestId: String, changes: List<SavedChanges>) -> Unit,
    private val undone: (requestId: String, changes: List<SavedChanges>) -> Unit,
) {
    /** The request that undid something last. */
    private val undoneIn = AtomicReference<String>()

    suspend fun apps(): DoorApps {
        val all = gateway.apps().map { it to gateway.assistantAccess(it.appId) }
        val allowed = all.filter { (_, access) -> access.read || access.change }
        return DoorApps(
            allowed.map { (app, access) -> DoorApp(app.appId, visibleText(app.name), access.read, access.change) },
            others = all.size - allowed.size,
        )
    }

    suspend fun tools(appId: String): DoorTools {
        val access = gateway.assistantAccess(appId)
        val app = gateway.apps().find { it.appId == appId } ?: return DoorTools(JsonArray(emptyList()))
        val manifest = Manifest.parse(app.manifestText)
        val usable = manifest.offeredTools.zip(manifest.toolList()).filter { (tool, _) -> tool.allowedBy(access) }
        return DoorTools(JsonArray(usable.map { it.second }))
    }

    /** An app that the assistant may not use looks to it like one that never existed. */
    private suspend fun allowedApp(appId: String): InstalledApp? {
        val app = gateway.apps().find { it.appId == appId } ?: return null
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
            changed(listOf(gateway.savedAs(change.changeId))).copy(notice = noticeFor(all, undoes = requestId))
        }
    }

    suspend fun undoLast(requestId: String, caller: Caller) = answer(caller) {
        when {
            isLocked() -> locked()
            // A loop in the assistant must not walk back through the whole history.
            undoneIn.getAndSet(requestId) == requestId ->
                refused("ONE_UNDO", "One request can undo only one earlier request. The person can ask again.")
            else -> undo(requestId) { gateway.undoLastRequest(during = requestId) }
        }
    }

    /** From the notice in the assistant's own window. The agent can't ask for this. */
    suspend fun undoShown(requestId: String, caller: Caller) = answer(caller) {
        if (isLocked()) locked() else undo(requestId) { gateway.undoLastRequest(only = requestId) }
    }

    private suspend fun undo(requestId: String, block: suspend () -> List<SavedChanges>): DoorResult = try {
        withContext(NonCancellable) {
            val changes = block()
            undone(requestId, changes)
            changed(changes).copy(notice = noticeFor(changes, undoes = null))
        }
    } catch (e: Refusal) {
        DoorResult(DoorStatus.REFUSED, message = e.forAssistant)
    }

    /** @param undoes null if [changes] are what was undone. */
    private suspend fun noticeFor(changes: List<SavedChanges>, undoes: String?): DoorNotice {
        val readable = changes.map { it.appId }.filter { gateway.assistantAccess(it).read }
        val words = changes.asNotice(undone = undoes == null) { it in readable }
        return DoorNotice(words.title, words.place, words.deletes, undoes)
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
        val full = changes.map { it.forAssistant(gateway.assistantAccess(it.appId).read) }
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
