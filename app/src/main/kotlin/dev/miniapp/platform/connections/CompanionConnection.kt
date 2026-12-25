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
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The companion's door with the one question that is asked before anything is sent through it. */
internal interface CompanionDoor : ConnectionsPort {
    /** May fail as a call between two apps does. */
    fun version(): Int
}

/**
 * Android's part of connecting to a service of another app. Apart from this, everything that decides whom this app
 * talks to is in [CompanionConnection], where a test can take each defense away and see it missed.
 */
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
        fun connected(door: CompanionDoor?)

        /** The other app stopped, was updated or was taken away. */
        fun gone()
    }
}

/** Sets something to happen later, and takes it back. */
internal interface IdleTimer {
    fun set(millis: Long, then: () -> Unit)
    fun clear()
}

/**
 * The connection to the companion's service for outside requests. It is made at the first request, only to the one
 * named class in the companion's package, and only after the companion was found to be signed like this app. The
 * signature is looked at again for every request, because the app under that name can be replaced at any time.
 *
 * The connection is given up a while after the last request, so the companion doesn't stay awake for nothing.
 */
internal class CompanionConnection(
    private val binding: CompanionBinding,
    private val trusted: () -> OtherApp,
    private val timer: IdleTimer = MainThreadTimer(),
) {
    constructor(context: Context) : this(AndroidBinding(context), { OtherApp.find(context, Door.COMPANION_PACKAGE) })

    private val lock = Mutex()
    private var bound: Bound? = null
    private var underWay = 0

    private class Bound(val link: CompanionBinding.Link, val found: CompletableDeferred<CompanionDoor?>) {
        @Volatile var ready: Found? = null
    }

    suspend fun find(): Found {
        synchronized(this) {
            underWay++
            timer.clear()
        }
        when (trusted()) {
            OtherApp.TRUSTED -> Unit
            // Also when a connection is open: it was made to the app that was there before.
            OtherApp.MISSING -> return Found.Missing.also { release() }
            OtherApp.OTHER_SIGNER -> return Found.OtherSigner.also { release() }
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
        val found = CompletableDeferred<CompanionDoor?>()
        val link = object : CompanionBinding.Link {
            override fun connected(door: CompanionDoor?) {
                found.complete(door)
            }

            // The companion stopped or was updated. The next request connects again and asks for its version again.
            override fun gone() {
                found.complete(null)
                if (synchronized(this@CompanionConnection) { bound?.link === this }) release()
            }
        }
        val next = Bound(link, found)
        // The class is named, so no other app can answer in the companion's place.
        val started = binding.bind(Door.COMPANION_PACKAGE, ConnectionsDoor.SERVICE_CLASS, link)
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
            ConnectionsDoor.VERSION -> Found.Ready(door)
            // It refused to say, as it does to anyone it doesn't know.
            null -> Found.Unreachable
            else -> Found.OtherVersion
        }
        // Gone while it was asked: then what it said counts for nothing, and the next request connects again.
        val still = synchronized(this) { bound === next }
        if (ready is Found.Ready && still) next.ready = ready else release()
        return if (ready is Found.Ready && !still) Found.Unreachable else ready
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

    private class Port(private val door: IConnectionsDoor) : CompanionDoor {
        override fun version(): Int = door.version()
        override fun call(requestId: String, request: String, reply: (String?) -> Unit) = door.call(requestId, request, stub(reply))
        override fun get(requestId: String, request: String, reply: (String?) -> Unit) = door.get(requestId, request, stub(reply))
        override fun cancel(requestId: String) = door.cancel(requestId)

        private fun stub(reply: (String?) -> Unit) = object : IConnectionReply.Stub() {
            override fun onReply(text: String?) = reply(text)
        }
    }
}
