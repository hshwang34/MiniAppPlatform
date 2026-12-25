package dev.miniapp.platform.connections

import dev.miniapp.connections.door.ConnectionsDoor
import dev.miniapp.core.Reply
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The platform's side of the companion's door: whom it asks, what it believes, and how long it waits. */
@OptIn(ExperimentalCoroutinesApi::class)
class CompanionBrokerTest {
    private class Port : ConnectionsPort {
        val calls = mutableListOf<Pair<String, String>>()
        val gets = mutableListOf<Pair<String, String>>()
        val cancelled = mutableListOf<String>()
        var reply: ((String?) -> Unit)? = null

        /** Answers at once with this. Null waits, as a slow service does. */
        var answer: String? = null
        var broken = false

        override fun call(requestId: String, request: String, reply: (String?) -> Unit) {
            calls += requestId to request
            sent(reply)
        }

        override fun get(requestId: String, request: String, reply: (String?) -> Unit) {
            gets += requestId to request
            sent(reply)
        }

        private fun sent(reply: (String?) -> Unit) {
            if (broken) throw IllegalStateException("The companion is gone")
            this.reply = reply
            answer?.let(reply)
        }

        override fun cancel(requestId: String) {
            cancelled += requestId
        }
    }

    private val port = Port()
    private var found: Found = Found.Ready(port)
    private var finds = 0
    private var done = 0
    private var ids = 0
    private val broker = CompanionBroker(find = { finds++; found }, newId = { "id-${ids++}" }, done = { done++ })
    private val values = JsonObject(mapOf("latitude" to JsonPrimitive(52.52)))

    private suspend fun forecast() = broker.call("weather", "forecast", values)

    // Whom it asks

    @Test
    fun `without the companion it says what is needed, and sends nothing`() = runTest {
        found = Found.Missing
        assertEquals(Reply.Unavailable(CompanionBroker.NEEDS_COMPANION), forecast())
        assertTrue("needs the MiniApps Assistant app" in CompanionBroker.NEEDS_COMPANION)
        assertTrue(port.calls.isEmpty())
    }

    @Test
    fun `a companion of another version is asked nothing, and the words say to update both`() = runTest {
        found = Found.OtherVersion
        assertEquals(Reply.Unavailable("Update MiniApps and MiniApps Assistant to the same version."), forecast())
        assertEquals(Reply.Unavailable(CompanionBroker.SAME_VERSION), broker.get("https://api.example.org/v1/a", listOf("https://api.example.org/v1/")))
        assertTrue(port.calls.isEmpty() && port.gets.isEmpty())
    }

    @Test
    fun `an app with the companion's name that someone else signed is sent nothing`() = runTest {
        for (other in listOf(Found.OtherSigner, Found.Unreachable)) {
            found = other
            assertEquals(Reply.Failed, forecast())
            assertEquals(Reply.Failed, broker.get("https://api.example.org/v1/a", listOf("https://api.example.org/v1/")))
        }
        assertTrue(port.calls.isEmpty() && port.gets.isEmpty())
    }

    @Test
    fun `the companion is looked for again for every request`() = runTest {
        port.answer = """{"status":"offline"}"""
        forecast()
        found = Found.OtherSigner
        assertEquals(Reply.Failed, forecast())
        assertEquals(2, finds)
        assertEquals(1, port.calls.size)
        // Told after each, so the connection can be given up.
        assertEquals(2, done)
    }

    // What it sends

    @Test
    fun `a request says the block, the operation and the values, and nothing about the app`() = runTest {
        port.answer = """{"status":"offline"}"""
        forecast()
        assertEquals("id-0" to """{"block":"weather","operation":"forecast","params":{"latitude":52.52}}""", port.calls.single())
        broker.get("https://api.example.org/v1/a?b=1", listOf("https://api.example.org/v1/"))
        assertEquals(
            "id-1" to """{"url":"https://api.example.org/v1/a?b=1","addresses":["https://api.example.org/v1/"]}""",
            port.gets.single(),
        )
    }

    @Test
    fun `an id is new for each request and never longer than the companion takes`() = runTest {
        port.answer = """{"status":"offline"}"""
        val long = CompanionBroker(find = { found }, newId = { "x".repeat(500) + ids++ })
        long.call("weather", "forecast", values)
        assertEquals(CompanionBroker.MAX_ID, port.calls.single().first.length)
        forecast()
        forecast()
        assertEquals(2, port.calls.drop(1).map { it.first }.distinct().size)
    }

    @Test
    fun `a request that is too long for the door is not sent`() = runTest {
        val big = JsonObject(mapOf("text" to JsonPrimitive("x".repeat(ConnectionsDoor.MAX_CALL))))
        assertEquals(Reply.Failed, broker.call("weather", "forecast", big))
        assertEquals(Reply.Failed, broker.get("https://api.example.org/v1/" + "x".repeat(ConnectionsDoor.MAX_CALL), listOf("https://api.example.org/v1/")))
        assertTrue(port.calls.isEmpty() && port.gets.isEmpty())
    }

    // What it believes

    @Test
    fun `each status is read as what it is`() {
        fun read(text: String) = CompanionBroker.read(text, ConnectionsDoor.MAX_CALL)
        assertEquals(Reply.Ok(JsonObject(mapOf("a" to JsonPrimitive(1)))), read("""{"status":"ok","data":{"a":1}}"""))
        assertEquals(Reply.Offline, read("""{"status":"offline"}"""))
        assertEquals(Reply.Failed, read("""{"status":"failed"}"""))
        assertEquals(Reply.Limited(30), read("""{"status":"limited","retryAfterSeconds":30}"""))
        // A service that didn't say for how long, and one that said nonsense.
        assertEquals(Reply.Limited(CompanionBroker.DEFAULT_WAIT_SECONDS), read("""{"status":"limited"}"""))
        assertEquals(Reply.Limited(1), read("""{"status":"limited","retryAfterSeconds":-5}"""))
        assertEquals(Reply.Limited(24 * 60 * 60), read("""{"status":"limited","retryAfterSeconds":2000000000}"""))
    }

    @Test
    fun `an answer that is unreadable, too long or doesn't hold together is a failure`() {
        val unreadable = listOf(
            "", "null", "[]", "{", "ok",
            """{"data":{"a":1}}""",
            """{"status":"OK","data":{}}""",
            """{"status":"done","data":{}}""",
            // A field this version doesn't know. Nothing is guessed.
            """{"status":"ok","data":{},"more":1}""",
            """{"status":"ok","data":{},"retryAfterSeconds":"soon"}""",
            // Fields that don't belong to their status.
            """{"status":"ok"}""",
            """{"status":"ok","data":{},"retryAfterSeconds":5}""",
            """{"status":"offline","data":{}}""",
            """{"status":"limited","data":{},"retryAfterSeconds":5}""",
        )
        for (text in unreadable) assertEquals(text, Reply.Failed, CompanionBroker.read(text, ConnectionsDoor.MAX_CALL))
        val long = """{"status":"ok","data":{"a":"${"x".repeat(200)}"}}"""
        assertEquals(Reply.Failed, CompanionBroker.read(long, longest = 100))
        assertTrue(CompanionBroker.read(long, longest = long.length) is Reply.Ok)
    }

    @Test
    fun `a companion that breaks or says nothing readable fails the request`() = runTest {
        port.broken = true
        assertEquals(Reply.Failed, forecast())
        port.broken = false
        val waiting = async { forecast() }
        runCurrent()
        // What the door gives when the companion's process died.
        port.reply!!(null)
        assertEquals(Reply.Failed, waiting.await())
    }

    @Test
    fun `only the first reply to a request counts`() = runTest {
        val waiting = async { forecast() }
        runCurrent()
        val reply = port.reply!!
        reply("""{"status":"offline"}""")
        reply("""{"status":"ok","data":{"a":1}}""")
        assertEquals(Reply.Offline, waiting.await())
        // Nor does a late one reach the next request.
        val next = async { forecast() }
        runCurrent()
        reply("""{"status":"ok","data":{"a":1}}""")
        runCurrent()
        assertFalse(next.isCompleted)
        port.reply!!("""{"status":"limited","retryAfterSeconds":9}""")
        assertEquals(Reply.Limited(9), next.await())
    }

    // How long it waits

    @Test
    fun `it waits for its own time, then fails and tells the companion to stop`() = runTest {
        val waiting = async { forecast() }
        advanceTimeBy(CompanionBroker.TIMEOUT_MILLIS - 1)
        assertFalse(waiting.isCompleted)
        assertTrue(port.cancelled.isEmpty())
        advanceTimeBy(2)
        assertEquals(Reply.Failed, waiting.await())
        assertEquals(listOf("id-0"), port.cancelled)
        // An answer after that goes nowhere.
        port.reply!!("""{"status":"ok","data":{"a":1}}""")
        assertEquals(1, done)
    }

    @Test
    fun `when the wait is cancelled, the companion is told to stop`() = runTest {
        val waiting = async { forecast() }
        runCurrent()
        waiting.cancel()
        runCurrent()
        assertEquals(listOf("id-0"), port.cancelled)
        assertEquals(1, done)
    }
}
