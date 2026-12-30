package dev.miniapp.platform.connections

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import dev.miniapp.assistant.door.Door
import dev.miniapp.connections.door.ConnectionsDoor
import dev.miniapp.connections.door.IConnectionReply
import dev.miniapp.connections.door.IConnectionsDoor
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Android's part of connecting to a service in another process. The rest is in [CompanionConnection], and tested there. */
internal interface CompanionBinding {
    /**
     * Asks Android for the one service with this class in this package, and for no other.
     *
     * @return false when Android gives no connection.
     */
    fun bind(packageName: String, className: String, link: Link): Boolean

    fun unbind(link: Link)

    interface Link {
        /** @param door null when the service gave nothing to talk to. */
        fun connected(door: ConnectionsPort?)

        /** The other process stopped. */
        fun gone()
    }
}

/** Sets something to happen later, and takes it back. */
internal interface IdleTimer {
    fun set(millis: Long, then: () -> Unit)
    fun clear()
}

/**
 * The connection from the main process, which has no internet, to the service for outside requests in the online one. It
 * is made at the first request, and given up a while after the last, so that process doesn't stay awake for nothing.
 */
internal class CompanionConnection(
    private val binding: CompanionBinding,
    private val timer: IdleTimer = MainThreadTimer(),
) {
    constructor(context: Context) : this(AndroidBinding(context))

    private val lock = Mutex()
    private var bound: Bound? = null
    private var underWay = 0

    private class Bound(val link: CompanionBinding.Link, val found: CompletableDeferred<ConnectionsPort?>) {
        @Volatile var ready: Found? = null
    }

    suspend fun find(): Found {
        synchronized(this) {
            underWay++
            timer.clear()
        }
        return lock.withLock { synchronized(this) { bound?.ready } ?: connect() }
    }

    /** After every request. */
    fun done() = synchronized(this) {
        underWay = (underWay - 1).coerceAtLeast(0)
        if (underWay == 0) timer.set(IDLE_MILLIS, ::releaseIfIdle)
    }

    private fun releaseIfIdle() {
        if (synchronized(this) { underWay == 0 }) release()
    }

    private fun release() {
        val old = synchronized(this) { bound.also { bound = null } } ?: return
        binding.unbind(old.link)
    }

    private suspend fun connect(): Found {
        release()
        val found = CompletableDeferred<ConnectionsPort?>()
        val link = object : CompanionBinding.Link {
            override fun connected(door: ConnectionsPort?) {
                found.complete(door)
            }

            // The online process stopped. The next request connects again.
            override fun gone() {
                found.complete(null)
                if (synchronized(this@CompanionConnection) { bound?.link === this }) release()
            }
        }
        val next = Bound(link, found)
        // The class is named, so no other app can answer in the online part's place.
        val started = binding.bind(Door.PACKAGE, ConnectionsDoor.SERVICE_CLASS, link)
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
        // Gone in the meantime: then the next request connects again.
        return synchronized(this) {
            if (bound === next) Found.Ready(door).also { next.ready = it } else Found.Unreachable
        }
    }

    internal companion object {
        const val CONNECT_MILLIS = 5_000L
        const val IDLE_MILLIS = 30_000L
    }
}

private class MainThreadTimer : IdleTimer {
    private val main = Handler(Looper.getMainLooper())
    override fun set(millis: Long, then: () -> Unit) {
        main.postDelayed(then, millis)
    }
    override fun clear() = main.removeCallbacksAndMessages(null)
}

private class AndroidBinding(private val context: Context) : CompanionBinding {
    private val connections = ConcurrentHashMap<CompanionBinding.Link, ServiceConnection>()

    override fun bind(packageName: String, className: String, link: CompanionBinding.Link): Boolean {
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) =
                link.connected(Port(IConnectionsDoor.Stub.asInterface(binder)))
            override fun onServiceDisconnected(name: ComponentName) = link.gone()
            override fun onBindingDied(name: ComponentName) = link.gone()
            override fun onNullBinding(name: ComponentName) = link.connected(null)
        }
        connections[link] = connection
        // An explicit component and no action: Android delivers this to that class or to nobody.
        val intent = Intent().setComponent(ComponentName(packageName, className))
        return try {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: SecurityException) {
            false
        }
    }

    override fun unbind(link: CompanionBinding.Link) {
        val connection = connections.remove(link) ?: return
        try {
            context.unbindService(connection)
        } catch (_: IllegalArgumentException) {
            // Android had taken it away already.
        }
    }

    private class Port(private val door: IConnectionsDoor) : ConnectionsPort {
        override fun call(requestId: String, request: String, reply: (String?) -> Unit) =
            door.call(requestId, request, stub(reply))
        override fun get(requestId: String, request: String, reply: (String?) -> Unit) =
            door.get(requestId, request, stub(reply))
        override fun cancel(requestId: String) = door.cancel(requestId)

        private fun stub(reply: (String?) -> Unit) = object : IConnectionReply.Stub() {
            override fun onReply(text: String?) = reply(text)
        }
    }
}
