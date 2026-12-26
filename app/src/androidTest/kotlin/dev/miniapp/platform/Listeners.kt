package dev.miniapp.platform

import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Counts what reaches this phone. */
internal class TcpListener : Closeable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val count = AtomicInteger()
    val received get() = count.get()
    val address = "127.0.0.1:${socket.localPort}"

    init {
        thread {
            try {
                while (true) {
                    val connection = socket.accept()
                    count.incrementAndGet()
                    connection.close()
                }
            } catch (_: SocketException) {
                // Closed.
            }
        }
    }

    override fun close() = socket.close()
}

/** Counts what reaches this phone. */
internal class UdpListener : Closeable {
    private val socket = DatagramSocket(0)
    private val count = AtomicInteger()
    val received get() = count.get()

    // WebRTC skips the loopback interface, so this uses the phone's network address.
    val host: String = checkNotNull(phoneAddress()) {
        "The phone has no network address, so these tests can't run. Is it in airplane mode?"
    }
    val port = socket.localPort
    val address = "$host:$port"

    init {
        thread {
            try {
                while (true) {
                    socket.receive(DatagramPacket(ByteArray(2048), 2048))
                    count.incrementAndGet()
                }
            } catch (_: SocketException) {
                // Closed.
            }
        }
    }

    override fun close() = socket.close()
}
