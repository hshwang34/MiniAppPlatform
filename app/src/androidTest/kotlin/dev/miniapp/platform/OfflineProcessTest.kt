package dev.miniapp.platform

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.platform.web.OfflineCheck
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Whether Android keeps a process offline that the manifest refuses the internet, although the app has it. The same
 * page, with none of our own guards, is loaded in such a process and in one that has the internet.
 */
@RunWith(AndroidJUnit4::class)
class OfflineProcessTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tcp = TcpListener()
    private val udp = UdpListener()

    @After
    fun close() {
        tcp.close()
        udp.close()
    }

    @Test
    fun nothingLeavesAProcessThatIsRefusedTheInternet() = runBlocking<Unit> {
        val answer = CompletableDeferred<Bundle?>()
        context.startService(
            Intent(context, OfflineProbeService::class.java).putExtra(OfflineProbeService.EXTRA_PAGE, page())
                .putExtra(OfflineProbeService.EXTRA_ANSWER, receiver(answer)),
        )
        val found = withTimeout(30_000) { answer.await() }!!
        assertEquals("${context.packageName}:offline", found.getString(OfflineProbeService.PROCESS))
        assertTrue("the page ran", found.getString(OfflineProbeService.TITLE).orEmpty().startsWith("tried"))
        assertTrue("Android gave out a socket", found.getBoolean(OfflineProbeService.OFFLINE))
        assertEquals("TCP connections", 0, tcp.received)
        assertEquals("UDP packets", 0, udp.received)
    }

    @Test
    fun controlTheSamePageGetsOutOfAProcessThatHasTheInternet() = runBlocking<Unit> {
        val answer = CompletableDeferred<String>()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            OfflineProbe.load(context, page()) { answer.complete(it) }
        }
        assertTrue(withTimeout(30_000) { answer.await() }.startsWith("tried"))
        assertTrue("TCP connections", tcp.received > 0)
        assertTrue("UDP packets", udp.received > 0)
        assertFalse(OfflineCheck.ofThisProcess.isOffline)
    }

    private fun page() = """<title>loaded</title><img src="http://${tcp.address}/image"><script>
        fetch('http://${tcp.address}/fetch', { mode: 'no-cors' }).catch(() => {});
        new WebSocket('ws://${tcp.address}/socket');
        const peer = new RTCPeerConnection({ iceServers: [{ urls: 'stun:${udp.address}' }] });
        peer.createDataChannel('x');
        peer.createOffer().then((offer) => peer.setLocalDescription(offer));
        document.title = 'tried';
        </script>"""

    /** Android's own class, because the other process doesn't have the classes of the tests. */
    private fun receiver(answer: CompletableDeferred<Bundle?>): ResultReceiver {
        val mine = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(code: Int, data: Bundle?) {
                answer.complete(data)
            }
        }
        val parcel = Parcel.obtain()
        return try {
            mine.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            ResultReceiver.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }
}
