package dev.miniapp.companion.connections

import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionStatus
import dev.miniapp.connections.door.WebRequest

/**
 * Answers what the platform asks. The one that goes online is in every build but the test build, which gets one that
 * answers from stand-ins. Both calls may take as long as the web takes, so they never run on a thread of the door.
 */
internal interface Broker {
    /** One operation of the catalog. */
    fun call(request: BlockRequest, asking: Asking): ConnectionReply

    /** One address below those the person approved. */
    fun get(request: WebRequest, asking: Asking): ConnectionReply
}

/** The reply to everything that is too large, unknown, malformed or refused. It never says which. */
internal val failed = ConnectionReply(ConnectionStatus.FAILED)

/** One request that is under way, so that it can be ended when the platform no longer waits. */
internal class Asking {
    private var cancelled = false
    private var end: (() -> Unit)? = null

    val isCancelled: Boolean
        @Synchronized get() = cancelled

    /** [end] runs when the request is cancelled, and at once when that already happened. */
    fun onCancel(end: () -> Unit) {
        val already = synchronized(this) {
            if (!cancelled) this.end = end
            cancelled
        }
        if (already) end()
    }

    fun cancel() {
        val end = synchronized(this) {
            cancelled = true
            this.end.also { this.end = null }
        }
        end?.invoke()
    }
}
