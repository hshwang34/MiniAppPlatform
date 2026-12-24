package dev.miniapp.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorTools
import dev.miniapp.assistant.door.IAssistantDoor
import dev.miniapp.assistant.door.IDoorReply
import dev.miniapp.assistant.door.IPhoneEvents
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.assistant.door.PhoneEvent
import dev.miniapp.assistant.door.PhoneState
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The door to the platform app. */
class DoorClient(private val context: Context) : PhoneDoor {
    private val door = MutableStateFlow<IAssistantDoor?>(null)
    private val asking = ConcurrentHashMap.newKeySet<CompletableDeferred<DoorResult>>()
    private val answering = ConcurrentHashMap.newKeySet<Channel<PhoneEvent>>()

    @Volatile private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            door.value = IAssistantDoor.Stub.asInterface(service)
        }

        override fun onServiceDisconnected(name: ComponentName) = lost()

        override fun onBindingDied(name: ComponentName) {
            lost()
            if (bound) {
                unbind()
                bind()
            }
        }

        override fun onNullBinding(name: ComponentName) = lost()
    }

    init {
        bind()
    }

    private fun bind() {
        val intent = Intent().setClassName(Door.PLATFORM_PACKAGE, Door.SERVICE_CLASS)
        bound = true
        val found = try {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: SecurityException) {
            false
        }
        if (!found) unbind()
    }

    private fun unbind() {
        if (!bound) return
        bound = false
        context.unbindService(connection)
    }

    private fun lost() {
        door.value = null
        for (one in asking) one.completeExceptionally(DoorClosed(DoorClosed.Why.STOPPED))
        for (one in answering) one.close(DoorClosed(DoorClosed.Why.STOPPED))
    }

    private suspend fun <T> ask(block: (IAssistantDoor) -> T): T {
        if (OtherApp.find(context, Door.PLATFORM_PACKAGE) == OtherApp.OTHER_SIGNER) {
            throw DoorClosed(DoorClosed.Why.OTHER_SIGNER)
        }
        if (!bound) throw DoorClosed(DoorClosed.Why.MISSING)
        val open = withTimeoutOrNull(OPEN_MILLIS) { door.filterNotNull().first() }
            ?: throw DoorClosed(DoorClosed.Why.MISSING)
        return withContext(Dispatchers.IO) {
            try {
                if (open.version() != Door.VERSION) throw DoorClosed(DoorClosed.Why.OUTDATED)
                block(open)
            } catch (e: RemoteException) {
                throw DoorClosed(DoorClosed.Why.STOPPED, e)
            } catch (e: SecurityException) {
                throw DoorClosed(DoorClosed.Why.MISSING, e)
            }
        }
    }

    override suspend fun apps(): DoorApps = Door.json.decodeFromString(ask { it.listApps() })

    override suspend fun tools(appId: String): DoorTools = Door.json.decodeFromString(ask { it.listTools(appId) })

    override suspend fun call(requestId: String, appId: String, tool: String, arguments: String): DoorResult =
        answer { door, reply -> door.callTool(requestId, appId, tool, arguments, reply) }

    override suspend fun undoLast(requestId: String): DoorResult =
        answer { door, reply -> door.undoLast(requestId, reply) }

    override suspend fun undoShown(requestId: String): DoorResult =
        answer { door, reply -> door.undoShown(requestId, reply) }

    override suspend fun phoneState(): PhoneState = Door.json.decodeFromString(ask { it.phoneState() })

    override suspend fun newPhoneConversation() = ask { it.newPhoneConversation() }

    override fun askPhone(words: String): Flow<PhoneEvent> = flow {
        val id = UUID.randomUUID().toString()
        val events = Channel<PhoneEvent>(Channel.UNLIMITED)
        val listener = object : IPhoneEvents.Stub() {
            override fun onEvent(json: String) {
                events.trySend(Door.json.decodeFromString<PhoneEvent>(json))
            }
        }
        var asked: IAssistantDoor? = null
        var ended = false
        answering += events
        try {
            ask {
                asked = it
                it.askPhone(id, words, listener)
            }
            while (!ended) {
                val event = events.receive()
                ended = event.isLast
                emit(event)
            }
        } finally {
            answering -= events
            if (!ended) try {
                asked?.stopAsking(id)
            } catch (_: RemoteException) {
                // Then it has stopped anyway.
            }
        }
    }

    private suspend fun answer(block: (IAssistantDoor, IDoorReply) -> Unit): DoorResult {
        val answer = CompletableDeferred<DoorResult>()
        val reply = object : IDoorReply.Stub() {
            override fun onResult(json: String) {
                answer.complete(Door.json.decodeFromString<DoorResult>(json))
            }
        }
        asking += answer
        try {
            ask { block(it, reply) }
            return answer.await()
        } finally {
            asking -= answer
        }
    }

    override fun close() {
        unbind()
        lost()
    }

    private companion object {
        const val OPEN_MILLIS = 10_000L
    }
}
