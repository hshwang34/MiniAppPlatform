package dev.miniapp.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorDecision
import dev.miniapp.assistant.door.DoorOutcome
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import dev.miniapp.assistant.door.DoorTools
import dev.miniapp.assistant.door.IAssistantDoor
import dev.miniapp.assistant.door.IDoorReply
import dev.miniapp.assistant.door.OtherApp
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The door to the platform app. When the platform stops, it opens the door again and asks what became of a change. */
class DoorClient(private val context: Context) : PhoneDoor {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val door = MutableStateFlow<IAssistantDoor?>(null)
    private val asking = ConcurrentHashMap.newKeySet<CompletableDeferred<DoorResult>>()

    /** What each waiting change still has to be told. Taking an entry out makes sure that it is told once. */
    private val waiting = ConcurrentHashMap<String, (DoorDecision) -> Unit>()
    @Volatile private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            door.value = IAssistantDoor.Stub.asInterface(service)
            for (ticket in waiting.keys) scope.launch { recover(ticket) }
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
        // The platform opens its approval screen itself, but Android has to know that this app, which is on
        // the screen, is fine with that.
        val flags = if (Build.VERSION.SDK_INT >= 34) {
            Context.BIND_AUTO_CREATE or Context.BIND_ALLOW_ACTIVITY_STARTS
        } else {
            Context.BIND_AUTO_CREATE
        }
        bound = true
        val found = try {
            context.bindService(intent, connection, flags)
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

    override suspend fun call(
        appId: String, tool: String, arguments: String, onDecision: (DoorDecision) -> Unit,
    ): DoorResult {
        val answer = CompletableDeferred<DoorResult>()
        val reply = object : IDoorReply.Stub() {
            @Volatile private var ticket: String? = null

            override fun onResult(json: String) {
                val result = Door.json.decodeFromString<DoorResult>(json)
                if (result.status == DoorStatus.WAITING) {
                    ticket = result.ticket
                    waiting[result.ticket!!] = onDecision
                }
                answer.complete(result)
            }

            override fun onDecision(json: String) {
                waiting.remove(ticket ?: return)?.invoke(Door.json.decodeFromString(json))
            }
        }
        asking += answer
        try {
            ask { it.callTool(appId, tool, arguments, reply) }
            return answer.await()
        } finally {
            asking -= answer
        }
    }

    /** The platform was away. It knows from its history whether a change was saved before it stopped. */
    private suspend fun recover(ticket: String) {
        repeat(RECOVER_TRIES) {
            val decision = try {
                Door.json.decodeFromString<DoorDecision>(ask { it.outcome(ticket) })
            } catch (_: DoorClosed) {
                null
            }
            if (decision != null && decision.outcome != DoorOutcome.WAITING) {
                waiting.remove(ticket)?.invoke(decision)
                return
            }
            delay(1_000)
        }
        // Shown as "can't tell".
        waiting.remove(ticket)?.invoke(DoorDecision(DoorOutcome.WAITING))
    }

    override fun close() {
        waiting.clear()
        unbind()
        lost()
        scope.cancel()
    }

    private companion object {
        const val OPEN_MILLIS = 10_000L
        /** Longer than the minute that a change can wait. */
        const val RECOVER_TRIES = 65
    }
}
