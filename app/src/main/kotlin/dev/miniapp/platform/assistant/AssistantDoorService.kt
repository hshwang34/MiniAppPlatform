package dev.miniapp.platform.assistant

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.IAssistantDoor
import dev.miniapp.assistant.door.IDoorReply
import dev.miniapp.assistant.door.IPhoneEvents
import dev.miniapp.assistant.door.isOwnApp
import dev.miniapp.core.Refusal
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** The way from the assistant, in the online process, to the mini-apps. Android lets in no other app. */
@AndroidEntryPoint
class AssistantDoorService : Service() {
    @Inject lateinit var door: AssistantDoor
    @Inject lateinit var phone: PhoneAssistant
    @Inject @DoorScope lateinit var scope: CoroutineScope

    override fun onBind(intent: Intent): IBinder = object : IAssistantDoor.Stub() {
        override fun listApps(): String = checked { Door.json.encodeToString(runBlocking { door.apps() }) }

        override fun listTools(appId: String): String = checked {
            Door.json.encodeToString(runBlocking { door.tools(appId) })
        }

        override fun callTool(
            requestId: String, appId: String, tool: String, argumentsJson: String, reply: IDoorReply,
        ): Unit = checked {
            // Not tied to this service, so that a change is saved and shown whole even if the assistant goes.
            scope.launch { door.call(requestId, appId, tool, argumentsJson, BinderCaller(reply)) }
        }

        override fun undoLast(requestId: String, reply: IDoorReply): Unit = checked {
            scope.launch { door.undoLast(requestId, BinderCaller(reply)) }
        }

        override fun undoShown(requestId: String, reply: IDoorReply): Unit = checked {
            scope.launch { door.undoShown(requestId, BinderCaller(reply)) }
        }

        override fun phoneState(): String = checked { Door.json.encodeToString(phone.state()) }

        override fun newPhoneConversation(): Unit = checked { phone.newConversation() }

        override fun askPhone(askId: String, words: String, events: IPhoneEvents): Unit = checked {
            phone.ask(askId, words) { event ->
                try {
                    events.onEvent(Door.json.encodeToString(event))
                } catch (_: RemoteException) {
                    // The assistant's app has stopped. Then onUnbind stops this too.
                }
            }
        }

        override fun stopAsking(askId: String): Unit = checked { phone.stop(askId) }
    }

    /** Nobody is connected any more: the panel has closed, or its app has stopped. */
    override fun onUnbind(intent: Intent): Boolean {
        phone.end()
        return super.onUnbind(intent)
    }

    private fun <T> checked(block: () -> T): T {
        if (!isOwnApp(Binder.getCallingUid())) {
            throw SecurityException("Only MiniApps itself can use this.")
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
        override fun result(result: DoorResult) = try {
            reply.onResult(Door.json.encodeToString(result))
        } catch (_: RemoteException) {
            // The assistant has stopped. The notice has told the person.
        }
    }
}
