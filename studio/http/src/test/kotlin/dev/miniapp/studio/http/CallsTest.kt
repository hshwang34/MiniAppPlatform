package dev.miniapp.studio.http

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Test

/** Closing can still send something. Android ends an app that does so on the thread of its screen. */
class CallsTest {
    private val closedOn = CopyOnWriteArrayList<Thread>()

    /** @param answered runs right after the answer has come, before anybody could use it. */
    private fun call(answered: () -> Unit = {}): Call {
        val request = Request.Builder().url("https://localhost/").build()
        return object : Call by OkHttpClient().newCall(request) {
            override fun enqueue(responseCallback: Callback) {
                val source = object : ForwardingSource(Buffer().writeUtf8("tea")) {
                    override fun close() {
                        closedOn += Thread.currentThread()
                        super.close()
                    }
                }
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                responseCallback.onResponse(this, response.body(source.buffer().asResponseBody()).build())
                answered()
            }
        }
    }

    /** This test's own thread stands for the one of the screen. */
    private fun assertClosedElsewhere(ask: suspend () -> Unit) {
        runBlocking {
            try {
                coroutineScope { ask() }
            } catch (_: CancellationException) {
            }
        }
        assertEquals("closed once", 1, closedOn.size)
        assertEquals("closed on the screen's thread", 0, closedOn.count { it == Thread.currentThread() })
    }

    @Test
    fun `an answer that nobody waits for any more is closed away from the screen`() = assertClosedElsewhere {
        val screen = currentCoroutineContext()
        call(answered = { screen.cancel() }).answer { it.body.string() }
    }

    @Test
    fun `so is one that is left while it is read`() = assertClosedElsewhere {
        val screen = currentCoroutineContext()
        call().answer { screen.cancel() }
    }

    @Test
    fun `and one that was not read to its end`() = assertClosedElsewhere {
        assertEquals(200, call().answer { it.code })
    }
}
