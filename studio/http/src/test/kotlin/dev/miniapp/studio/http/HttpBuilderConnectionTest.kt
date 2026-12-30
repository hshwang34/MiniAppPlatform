package dev.miniapp.studio.http

import dev.miniapp.studio.connection.Accepted
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.ContractJson
import dev.miniapp.studio.connection.Photo
import dev.miniapp.studio.connection.RefusedCode
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class HttpBuilderConnectionTest {
    @get:Rule
    val limit: Timeout = Timeout.seconds(20)

    private val server = MockWebServer()
    private lateinit var connection: BuilderConnection

    @Before
    fun open() {
        connection = server.startSecurely(newCertificate()).let { (door, known) -> door.connect { known } }
    }

    @After
    fun close() = server.close()

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    private fun answer(body: String, status: Int = 200) = server.enqueue(MockResponse(status, body = body))

    private val accepted = """{"projectId":"p_1f0c9a7be2d43586","lastEventId":3,"later":true}"""

    @Test
    fun `a message carries its number, the token and its photos`() = test {
        answer(accepted, 202)
        val photo = byteArrayOf(1, 2, 3)
        assertEquals(Accepted("p_1f0c9a7be2d43586", 3), connection.start("request-1", "My year", listOf(Photo(photo))))

        val request = server.takeRequest()
        assertEquals("POST /v1/projects HTTP/1.1", request.requestLine)
        assertEquals("Bearer $CODE", request.headers["Authorization"])
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
        assertNull(request.headers["Origin"])
        val body = ContractJson.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("request-1", body["requestId"]!!.jsonPrimitive.content)
        val sent = body["photos"]!!.jsonArray.single().jsonObject
        assertEquals("image/jpeg", sent["type"]!!.jsonPrimitive.content)
        assertArrayEquals(photo, Base64.decode(sent["data"]!!.jsonPrimitive.content))
    }

    @Test
    fun `a lost stream fails and continues after the last event`() = test {
        val first = """{"type":"progress","id":1,"step":"building","text":"One"}"""
        val second = """{"type":"progress","id":2,"step":"building","text":"Two"}"""
        server.enqueue(stream(": hello\n\nid: 1\nevent: progress\ndata: $first\n\n"))
        server.enqueue(stream("id: 2\nevent: progress\ndata: $second\n\n"))

        val seen = mutableListOf<BuilderEvent>()
        var opened = 0
        for (round in 1..2) assertUnreachable {
            connection.events("p_1", seen.lastOrNull()?.id ?: 0) { opened++ }.collect { seen += it }
        }
        assertEquals(listOf(1, 2), seen.map { it.id })
        assertEquals(2, opened)
        assertEquals("0", server.takeRequest().url.queryParameter("after"))
        assertEquals("1", server.takeRequest().url.queryParameter("after"))
    }

    @Test
    fun `leaving stops an open stream`() = test {
        val event = """{"type":"progress","id":1,"step":"building","text":"One"}"""
        server.enqueue(
            stream("data: $event\n\n" + ": wait\n".repeat(1_000)).newBuilder()
                .throttleBody(200, 1, TimeUnit.SECONDS).build(),
        )
        withTimeout(5.seconds) { assertEquals(1, connection.events("p_1", 0).first().id) }
    }

    @Test
    fun `leaving stops a waiting request`() = test {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        withTimeout(5.seconds) {
            val call = async { connection.projects() }
            withContext(Dispatchers.IO) { server.takeRequest() }
            call.cancel()
            call.join()
        }
    }

    @Test
    fun `an event that is not readable ends the stream`() = test {
        server.enqueue(stream("data: {\"type\":\"plan\"}\n\n"))
        assertUnreachable { connection.events("p_1", 0).toList() }
    }

    @Test
    fun `an event without an end is stopped, and many small ones are not`() = test {
        server.enqueue(stream("data: " + "x".repeat(300 * 1024)))
        assertUnreachable { connection.events("p_1", 0).toList() }

        val event = """data: {"type":"progress","id":1,"step":"building","text":"${"x".repeat(1_000)}"}"""
        server.enqueue(stream("$event\n\n".repeat(400)))
        var seen = 0
        assertUnreachable { connection.events("p_1", 0).collect { seen++ } }
        assertEquals(400, seen)
    }

    @Test
    fun `each refusal has its own meaning`() = test {
        fun error(code: String) = """{"error":{"code":"$code","message":"For a log"}}"""
        for ((status, code, expected) in listOf(
            Triple(409, "busy", RefusedCode.BUSY),
            Triple(409, "choice_closed", RefusedCode.CHOICE_CLOSED),
            Triple(409, "request_reused", RefusedCode.REQUEST_REUSED),
            Triple(404, "not_found", RefusedCode.NOT_FOUND),
            Triple(413, "too_large", RefusedCode.TOO_LARGE),
            Triple(429, "too_many", RefusedCode.TOO_MANY),
            Triple(400, "bad_request", RefusedCode.BAD_REQUEST),
        )) {
            answer(error(code), status)
            assertRefused(expected) { connection.cancel("p_1", "request-1") }
        }
        answer(error("unauthorized"), 401)
        try {
            connection.projects()
            throw AssertionError("Expected a pairing problem")
        } catch (_: BuilderProblem.NotPaired) {
        }
        // The stream reports the same problems.
        answer(error("not_found"), 404)
        assertRefused(RefusedCode.NOT_FOUND) { connection.events("p_1", 0).toList() }
        // A fault in the service may pass, so the request can be sent again.
        answer(error("internal"), 500)
        assertUnreachable { connection.projects() }
        answer("not json")
        assertUnreachable { connection.projects() }
    }

    @Test
    fun `it says whether real AI does the work, and knows its own service`() = test {
        fun status(agent: String, service: String = "miniapp-builder", version: Int = 1) =
            answer("""{"service":"$service","apiVersion":$version,"agent":"$agent","maxRequestBytes":9}""")
        status("scripted")
        assertTrue(connection.status().isScripted)
        status("claude")
        assertFalse(connection.status().isScripted)
        status("claude", service = "something-else")
        assertUnreachable { connection.status() }
        status("claude", version = 2)
        assertUnreachable { connection.status() }
    }

    @Test
    fun `a redirect is not followed`() = test {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/elsewhere")).build())
        assertUnreachable { connection.projects() }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a file larger than allowed is refused`() = test {
        val id = "f_" + "a".repeat(32)
        answer("12345")
        assertArrayEquals("12345".encodeToByteArray(), connection.file(id, 5))
        answer("123456")
        assertRefused(RefusedCode.TOO_LARGE) { connection.file(id, 5) }
    }

    @Test
    fun `only this device's own address is allowed`() {
        for (address in listOf(
            "https://example.com",
            "https://192.168.1.2:8737",
            "https://127.0.0.1.example.com",
            "http://127.0.0.1:8737",
        )) {
            assertThrows(IllegalArgumentException::class.java) { HttpBuilderDoor(address) }
        }
    }

    private fun stream(text: String) = MockResponse.Builder()
        .addHeader("Content-Type", "text/event-stream").body(text).build()

    private suspend fun assertUnreachable(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: BuilderProblem.Unreachable) {
            return
        }
        throw AssertionError("Expected a lost connection")
    }

    private suspend fun assertRefused(code: RefusedCode, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: BuilderProblem.Refused) {
            assertEquals(code, e.code)
            return
        }
        throw AssertionError("Expected $code")
    }
}
