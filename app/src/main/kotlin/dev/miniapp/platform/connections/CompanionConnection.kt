package dev.miniapp.platform.connections

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.connections.door.ConnectionsDoor
import dev.miniapp.connections.door.IConnectionReply
import dev.miniapp.connections.door.IConnectionsDoor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The connection to the companion's service for outside requests. It is made at the first request, only to the one
 * named class in the companion's package, and only after the companion was found to be signed like this app. The
 * signature is looked at again for every request, because the app under that name can be replaced at any time.
 *
 * The connection is given up a while after the last request, so the companion doesn't stay awake for nothing.
 */
internal class CompanionConnection(
    private val context: Context,
    private val trusted: () -> OtherApp = { OtherApp.find(context, Door.COMPANION_PACKAGE) },
) {
    private val lock = Mutex()
    private val main = Handler(Looper.getMainLooper())
    private var bound: Bound? = null
    private var underWay = 0

    private class Bound(val connection: ServiceConnection, val found: CompletableDeferred<IConnectionsDoor?>) {
        @Volatile var ready: Found? = null
    }

    suspend fun find(): Found {
        synchronized(this) {
            underWay++
            main.removeCallbacksAndMessages(null)
        }
        when (trusted()) {
            OtherApp.TRUSTED -> Unit
            OtherApp.MISSING -> return Found.Missing.also { release() }
            OtherApp.OTHER_SIGNER -> return Found.OtherSigner.also { release() }
        }
        return lock.withLock { bound?.ready ?: connect() }
    }

    /** After every request. */
    fun done() = synchronized(this) {
        underWay = (underWay - 1).coerceAtLeast(0)
        if (underWay == 0) main.postDelayed(::releaseIfIdle, IDLE_MILLIS)
    }

    private fun releaseIfIdle() {
        if (synchronized(this) { underWay == 0 }) release()
    }

    private fun release() {
        val old = synchronized(this) { bound.also { bound = null } } ?: return
        try {
            context.unbindService(old.connection)
        } catch (_: IllegalArgumentException) {
            // Android had taken it away already.
        }
    }

    private suspend fun connect(): Found {
        release()
        val found = CompletableDeferred<IConnectionsDoor?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                found.complete(IConnectionsDoor.Stub.asInterface(binder))
            }

            // The companion stopped or was updated. The next request connects again and asks for its version again.
            override fun onServiceDisconnected(name: ComponentName) = gone()
            override fun onBindingDied(name: ComponentName) = gone()
            override fun onNullBinding(name: ComponentName) {
                found.complete(null)
            }

            private fun gone() {
                found.complete(null)
                if (synchronized(this@CompanionConnection) { bound?.connection === this }) release()
            }
        }
        val next = Bound(connection, found)
        // The class is named, so no other app can answer in the companion's place.
        val intent = Intent().setComponent(ComponentName(Door.COMPANION_PACKAGE, ConnectionsDoor.SERVICE_CLASS))
        val started = try {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: SecurityException) {
            false
        }
        synchronized(this) { bound = next }
        if (!started) {
            release()
            return Found.Unreachable
        }
        val door = withTimeoutOrNull(CONNECT_MILLIS) { found.await() }
        if (door == null) {
            release()
            return Found.Unreachable
        }
        // Asked first and on another thread, because it waits for the other app.
        val version = withContext(Dispatchers.IO) {
            try {
                door.version()
            } catch (_: Exception) {
                null
            }
        }
        val ready = when (version) {
            ConnectionsDoor.VERSION -> Found.Ready(Port(door))
            // It refused to say, as it does to anyone it doesn't know.
            null -> Found.Unreachable
            else -> Found.OtherVersion
        }
        if (ready is Found.Ready) next.ready = ready else release()
        return ready
    }

    private class Port(private val door: IConnectionsDoor) : ConnectionsPort {
        override fun call(requestId: String, request: String, reply: (String?) -> Unit) = door.call(requestId, request, stub(reply))
        override fun get(requestId: String, request: String, reply: (String?) -> Unit) = door.get(requestId, request, stub(reply))
        override fun cancel(requestId: String) = door.cancel(requestId)

        private fun stub(reply: (String?) -> Unit) = object : IConnectionReply.Stub() {
            override fun onReply(text: String?) = reply(text)
        }
    }

    private companion object {
        const val CONNECT_MILLIS = 5_000L
        const val IDLE_MILLIS = 30_000L
    }
}
