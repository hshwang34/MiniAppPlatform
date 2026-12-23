package dev.miniapp.platform

import android.Manifest
import android.content.pm.PackageManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.webkit.ProxyController
import dev.miniapp.core.ToolOutcome
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A hostile mini-app tries to reach real listeners on the phone. This build has the INTERNET permission,
 * unlike the real app, so these tests check the WebView guards on their own. The control tests prove
 * that the listeners would notice a connection.
 */
@RunWith(AndroidJUnit4::class)
class NetworkIsolationTest {
    private val platform = TestPlatform()
    private val tcp = TcpListener()
    private val udp = UdpListener()

    @After
    fun close() {
        tcp.close()
        udp.close()
        platform.close()
    }

    @Test
    fun thisBuildCouldUseTheNetwork() = assertEquals(
        PackageManager.PERMISSION_GRANTED,
        platform.context.checkSelfPermission(Manifest.permission.INTERNET),
    )

    @Test
    fun controlAnOrdinaryPageReachesTheTcpListener() = runBlocking<Unit> {
        withOrdinaryPage { it.loadUrl("http://${tcp.address}/") }
        waitUntil { tcp.received > 0 }
    }

    @Test
    fun controlAConnectionHintReachesTheTcpListener() = runBlocking<Unit> {
        val page = """<link rel="preconnect" href="http://${tcp.address}/">"""
        withOrdinaryPage { it.loadDataWithBaseURL("http://control.invalid/", page, "text/html", "utf-8", null) }
        waitUntil { tcp.received > 0 }
    }

    @Test
    fun controlAPacketReachesTheUdpListener() = runBlocking<Unit> {
        DatagramSocket().use {
            it.send(DatagramPacket(ByteArray(1), 1, InetAddress.getByName(udp.host), udp.port))
        }
        waitUntil { udp.received > 0 }
    }

    @Test
    fun controlAnOrdinaryPageReachesTheUdpListenerWithWebRtc() = runBlocking<Unit> {
        val page = """<script>
            const peer = new RTCPeerConnection({ iceServers: [{ urls: 'stun:${udp.address}' }] });
            peer.createDataChannel('x');
            peer.createOffer().then((offer) => peer.setLocalDescription(offer));
            </script>"""
        withOrdinaryPage { it.loadDataWithBaseURL("https://control.invalid/", page, "text/html", "utf-8", null) }
        waitUntil { udp.received > 0 }
    }

    @Test
    fun webRtcCannotBeUsedOrRecovered() = assertNothingArrives("webrtc")

    @Test
    fun requestsSocketsImagesAndWorkersReachNothing() = assertNothingArrives("requests")

    @Test
    fun connectionHintsReachNothing() = assertNothingArrives("hints")

    @Test
    fun navigationPopupsAndFormsReachNothing() = assertNothingArrives("navigation")

    @Test
    fun anotherPackagedPageCannotBringWebRtcBack() = runBlocking<Unit> {
        val hostile = platform.install("hostile-app")
        val open = platform.open(hostile)
        withTimeout(10_000) { while (open.run("document.title") != "\"Hostile\"") delay(50) }
        // Unlike a link, a reload of a changed address does not ask the platform first.
        open.run("history.pushState(null, '', '/evil.html'); location.reload()")
        delay(2_000)
        assertNotEquals("\"Evil\"", open.run("document.title"))
        assertEquals("0", open.run("window.length"))
        val recovered = "[window, ...Array.from({ length: window.length }, (_, i) => window[i])]" +
            ".some((scope) => scope.RTCPeerConnection)"
        assertEquals("false", open.run(recovered))
        open.close()
        platform.deleteFiles(hostile)
    }

    private fun assertNothingArrives(group: String) = runBlocking<Unit> {
        val hostile = platform.install("hostile-app")
        platform.allow(hostile, read = true)
        val outcome = platform.gateway.callTool(
            hostile.appId, "attack", arguments("tcp" to tcp.address, "stun" to udp.address, "group" to group),
        ) as ToolOutcome.Completed
        platform.deleteFiles(hostile)
        val report = outcome.result["structuredContent"] as JsonObject
        assertEquals("ways that got WebRTC back", JsonArray(emptyList()), report.jsonObject["recovered"])
        assertEquals("TCP connections", 0, tcp.received)
        assertEquals("UDP packets", 0, udp.received)
    }

    private val ordinaryPages = mutableListOf<WebView>()

    /** A WebView without any of the platform's guards. */
    private suspend fun withOrdinaryPage(load: (WebView) -> Unit) = withContext(Dispatchers.Main) {
        // The platform's block covers every WebView in the process, so lift it for this page.
        suspendCancellableCoroutine { done ->
            ProxyController.getInstance().clearProxyOverride(Runnable::run) { done.resume(Unit) }
        }
        val page = WebView(platform.context)
        ordinaryPages += page
        page.settings.javaScriptEnabled = true
        page.webViewClient = WebViewClient()
        load(page)
    }

    @After
    fun closeOrdinaryPages() = runBlocking<Unit> {
        withContext(Dispatchers.Main) { ordinaryPages.forEach { it.destroy() } }
    }

    private suspend fun waitUntil(condition: () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(50)
    }
}

private class TcpListener : Closeable {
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

private class UdpListener : Closeable {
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
