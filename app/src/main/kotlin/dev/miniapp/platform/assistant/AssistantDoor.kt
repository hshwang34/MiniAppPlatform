package dev.miniapp.platform.assistant

import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorApp
import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorDecision
import dev.miniapp.assistant.door.DoorOutcome
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import dev.miniapp.assistant.door.DoorTools
import dev.miniapp.core.Actor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Clock
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.PendingChange
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.visibleText
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Where the answer to one tool call goes. */
interface Caller {
    /** False once the assistant's app has stopped. */
    val alive: Boolean
    fun result(result: DoorResult)
    fun decision(decision: DoorDecision)
}

/**
 * What the assistant can do, and nothing more. It passes calls to the [Gateway], which keeps the rules about
 * access, previews and saving. This class adds that every change opens the platform's approval screen, one at
 * a time, and that the assistant hears what became of it.
 *
 * [approve] and [leave] are for [ApprovalActivity] only. The assistant's side of the door can't reach them.
 *
 * @param showApproval opens the approval screen, which then calls [shown].
 */
class AssistantDoor(
    private val gateway: Gateway,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val showApproval: () -> Unit,
) {
    private class Approval(val change: PendingChange, val caller: Caller) {
        val shown = CompletableDeferred<Unit>()
    }

    /** Taken from the start of a changing call until its change is decided. */
    private val changing = AtomicBoolean()
    private val deciding = Mutex()
    @Volatile private var approval: Approval? = null

    private val _waiting = MutableStateFlow<PendingChange?>(null)

    /** The change on the approval screen. Null once it is decided. */
    val waiting: StateFlow<PendingChange?> = _waiting.asStateFlow()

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

    suspend fun call(appId: String, toolName: String, argumentsText: String, caller: Caller) {
        val result = try {
            run(appId, toolName, argumentsText, caller)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refusal) {
            // Never the code or the message for the person, which can reveal saved data. The words can name the
            // app, so they are dropped too if the person has turned access off in the meantime.
            if (allowedApp(appId) == null) unknownApp() else DoorResult(DoorStatus.REFUSED, message = e.forAssistant)
        } catch (_: Exception) {
            refused("FAILED", "Something went wrong. Nothing was saved.")
        }
        if (result != null) caller.result(result)
    }

    /** Null when the answer was already given, because a change is waiting. */
    private suspend fun run(appId: String, toolName: String, argumentsText: String, caller: Caller): DoorResult? {
        val arguments = parse(argumentsText)
            ?: return refused(RefusalCode.INVALID_INPUT.name, "The input is not readable, or it is too long.")
        val app = allowedApp(appId) ?: return unknownApp()
        val changes = Manifest.parse(app.manifestText).tool(toolName)?.readOnly == false
        if (changes && !changing.compareAndSet(false, true)) {
            return refused("CHANGE_WAITING", "Another change is still waiting for a decision.")
        }
        var handedOver = false
        try {
            return when (val outcome = gateway.callTool(appId, toolName, arguments)) {
                is ToolOutcome.NeedsConfirmation -> {
                    // Nobody has seen it yet, and nobody is left who asked for it.
                    if (!caller.alive) {
                        gateway.cancel(outcome.change.changeId)
                        return null
                    }
                    handedOver = true
                    ask(Approval(outcome.change, caller))
                    null
                }
                else -> {
                    val result = outcome.forAssistant
                    if (result.toString().length > Door.MAX_TEXT) {
                        refused("RESULT_TOO_LONG", "The answer was too long. Ask for less at once.")
                    } else {
                        DoorResult(DoorStatus.DONE, result)
                    }
                }
            }
        } finally {
            if (changes && !handedOver) changing.set(false)
        }
    }

    private suspend fun ask(asked: Approval) {
        deciding.withLock {
            approval = asked
            _waiting.value = asked.change
        }
        val expiresIn = (asked.change.expiresAt - clock.monotonicMillis()).coerceAtLeast(0)
        // First, so that the assistant has made way before the approval screen appears.
        asked.caller.result(
            DoorResult(DoorStatus.WAITING, ticket = asked.change.changeId, expiresInMillis = expiresIn),
        )
        scope.launch {
            try {
                showApproval()
            } catch (_: RuntimeException) {
                // Handled below, like a screen that Android silently did not open.
            }
            if (withTimeoutOrNull(SHOW_WITHIN_MILLIS) { asked.shown.await() } == null) {
                dismiss(asked, DoorOutcome.NOT_SHOWN)
            }
            delay(asked.change.expiresAt - clock.monotonicMillis())
            dismiss(asked, DoorOutcome.EXPIRED)
        }
    }

    // For the approval screen

    fun shown(changeId: String) {
        approval?.takeIf { it.change.changeId == changeId }?.shown?.complete(Unit)
    }

    /** Saves the change on the screen, or returns why that was not possible. Only the person gets the reason. */
    suspend fun approve(changeId: String): String? = withContext(NonCancellable) {
        deciding.withLock {
            val asked = approval?.takeIf { it.change.changeId == changeId }
                ?: return@withLock "This change is no longer waiting, so nothing was saved now."
            val (outcome, reason) = try {
                gateway.confirm(changeId)
                DoorOutcome.APPROVED to null
            } catch (e: Refusal) {
                val expired = e.code == RefusalCode.CHANGE_EXPIRED
                (if (expired) DoorOutcome.EXPIRED else DoorOutcome.DECLINED) to e.message
            } catch (_: Exception) {
                // A save that was cut off is undone as a whole, but only the history knows for certain.
                if (isSaved(changeId)) DoorOutcome.APPROVED to null
                else DoorOutcome.DECLINED to "Something went wrong. Nothing was saved."
            }
            finish(asked, DoorDecision(outcome))
            reason
        }
    }

    /** The person said no, or left the screen, which counts as no. */
    suspend fun leave(changeId: String) {
        val asked = approval?.takeIf { it.change.changeId == changeId } ?: return
        val expired = clock.monotonicMillis() >= asked.change.expiresAt
        dismiss(asked, if (expired) DoorOutcome.EXPIRED else DoorOutcome.DECLINED)
    }

    private suspend fun dismiss(asked: Approval, outcome: DoorOutcome) = withContext(NonCancellable) {
        deciding.withLock {
            if (approval !== asked) return@withLock
            try {
                gateway.cancel(asked.change.changeId)
            } catch (_: Exception) {
                // From here on nobody can approve it, and it expires by itself.
            }
            finish(asked, DoorDecision(outcome))
        }
    }

    private fun finish(asked: Approval, decision: DoorDecision) {
        approval = null
        _waiting.value = null
        changing.set(false)
        asked.caller.decision(decision)
    }

    // After a lost connection

    /**
     * Waiting changes live only in this process. So one that is neither waiting nor in the history was not
     * saved, and never will be.
     */
    suspend fun outcome(ticket: String): DoorDecision = deciding.withLock {
        DoorDecision(
            when {
                approval?.change?.changeId == ticket -> DoorOutcome.WAITING
                isSaved(ticket) -> DoorOutcome.APPROVED
                else -> DoorOutcome.NOT_SAVED
            },
        )
    }

    private suspend fun isSaved(changeId: String) =
        gateway.activity().any { it.changeId == changeId && it.actor == Actor.ASSISTANT }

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
        const val SHOW_WITHIN_MILLIS = 5_000L
        private const val MAX_DEPTH = 32
    }
}
