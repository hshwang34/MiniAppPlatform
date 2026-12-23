package dev.miniapp.platform.assistant

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorDecision
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.IAssistantDoor
import dev.miniapp.assistant.door.IDoorReply
import dev.miniapp.core.Refusal
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** The only way into the platform from outside. Android lets in only apps with the same signature. */
@AndroidEntryPoint
class AssistantDoorService : Service() {
    @Inject lateinit var door: AssistantDoor
    @Inject @DoorScope lateinit var scope: CoroutineScope
    private val callers by lazy { CallerCheck(this) }

    override fun onBind(intent: Intent): IBinder = object : IAssistantDoor.Stub() {
        override fun version(): Int = checked { Door.VERSION }

        override fun listApps(): String = checked { Door.json.encodeToString(runBlocking { door.apps() }) }

        override fun listTools(appId: String): String = checked {
            Door.json.encodeToString(runBlocking { door.tools(appId) })
        }

        override fun callTool(appId: String, tool: String, argumentsJson: String, reply: IDoorReply): Unit = checked {
            // Not tied to this service: a change that is on the screen can still be decided after the
            // assistant has gone.
            scope.launch { door.call(appId, tool, argumentsJson, BinderCaller(reply)) }
        }

        override fun outcome(ticket: String): String = checked {
            Door.json.encodeToString(runBlocking { door.outcome(ticket) })
        }
    }

    private fun <T> checked(block: () -> T): T {
        if (!callers.isCompanion(Binder.getCallingUid())) {
            throw SecurityException("Only the platform's own assistant can use this.")
        }
        // Android passes only a few kinds of exception on to the caller.
        return try {
            block()
        } catch (e: Refusal) {
            throw IllegalStateException(e.forAssistant)
        }
    }

    private class BinderCaller(private val reply: IDoorReply) : Caller {
        override val alive get() = reply.asBinder().isBinderAlive
        override fun result(result: DoorResult) = send { reply.onResult(Door.json.encodeToString(result)) }
        override fun decision(decision: DoorDecision) = send { reply.onDecision(Door.json.encodeToString(decision)) }

        private fun send(block: () -> Unit) = try {
            block()
        } catch (_: RemoteException) {
            // The assistant has stopped. It asks for the outcome when it comes back.
        }
    }
}
