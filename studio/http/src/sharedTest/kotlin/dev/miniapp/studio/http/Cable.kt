package dev.miniapp.studio.http

import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

/** Leads from one port to another, as `adb reverse` does, and can be plugged in somewhere else. */
class Cable(@Volatile private var target: Int) : AutoCloseable {
    private val server = ServerSocket(0)
    private val open = ConcurrentLinkedQueue<Socket>()
    val port get() = server.localPort

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                val here = server.accept().also(open::add)
                val there = Socket("127.0.0.1", target).also(open::add)
                pass(here, there)
                pass(there, here)
            }
        }
    }

    private fun pass(from: Socket, to: Socket) = thread(isDaemon = true) {
        runCatching { from.getInputStream().copyTo(to.getOutputStream()) }
        from.close()
        to.close()
    }

    /** Ends what is open. The next connection goes to [other]. */
    fun plugInto(other: Int) {
        target = other
        while (true) (open.poll() ?: break).close()
    }

    override fun close() {
        server.close()
        plugInto(target)
    }
}
