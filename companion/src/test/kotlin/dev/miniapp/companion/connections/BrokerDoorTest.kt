package dev.miniapp.companion.connections

import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionStatus
import dev.miniapp.connections.door.ConnectionsDoor
import dev.miniapp.connections.door.WebRequest
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BrokerDoorTest {
    private val platform = 20
    private val stranger = 30

    /** Holds the platform's permission and its package name, but another signer made it. */
    private val impostor = 40
    private val workers = Later()
    private val broker = Scripted()
    private val door = BrokerDoor(
        Callers(
            object : InstalledApps {
                override val ownUid = 10

                override fun signedLikeThisApp(uid: Int) = uid == platform

                override fun packagesOf(uid: Int) = listOf(if (uid == stranger) "a.stranger" else "the.platform")
            },
            "the.platform",
        ),
        broker,
        workers,
    )
    private val replies = mutableListOf<String>()
    private val reply = Reply { replies += it }

    private val weather = """{"block":"weather","operation":"forecast","params":{"days":3}}"""
    private val address = """{"url":"https://data.example.org/v1/items","addresses":["https://data.example.org/v1/"]}"""
    private val failed = """{"status":"failed"}"""

    @Test
    fun `the platform is told the version`() {
        assertEquals(ConnectionsDoor.VERSION, door.version(platform))
    }

    @Test
    fun `a stranger and a wrong signer are told nothing, and nothing is asked for them`() {
        for (caller in listOf(stranger, impostor)) {
            assertThrows(SecurityException::class.java) { door.version(caller) }
            door.call(caller, "1", weather, reply)
            door.get(caller, "2", address, reply)
        }
        workers.runAll()
        assertEquals(emptyList<String>(), replies)
        assertEquals(emptyList<Any>(), broker.asked)
    }

    @Test
    fun `the caller is checked again on every call`() {
        door.call(platform, "1", weather, reply)
        door.call(impostor, "2", weather, reply)
        door.call(platform, "3", weather, reply)
        workers.runAll()
        assertEquals(2, broker.asked.size)
        assertEquals(2, replies.size)
    }

    @Test
    fun `a call is answered once, with what the broker found`() {
        broker.answer = ConnectionReply(ConnectionStatus.OK, buildJsonObject { put("days", 3) })
        door.call(platform, "1", weather, reply)
        workers.runAll()
        assertEquals(listOf("""{"status":"ok","data":{"days":3}}"""), replies)
        assertEquals(listOf<Any>(BlockRequest("weather", "forecast", JsonObject(mapOf("days" to JsonPrimitive(3))))), broker.asked)
    }

    @Test
    fun `a get is answered once, with what the broker found`() {
        broker.answer = ConnectionReply(ConnectionStatus.LIMITED, retryAfterSeconds = 60)
        door.get(platform, "1", address, reply)
        workers.runAll()
        assertEquals(listOf("""{"status":"limited","retryAfterSeconds":60}"""), replies)
        assertEquals(
            listOf<Any>(WebRequest("https://data.example.org/v1/items", listOf("https://data.example.org/v1/"))),
            broker.asked,
        )
    }

    @Test
    fun `the thread that brings a call never waits for the answer`() {
        door.call(platform, "1", weather, reply)
        door.get(platform, "2", address, reply)
        assertEquals(emptyList<Any>(), broker.asked)
        assertEquals(emptyList<String>(), replies)
        assertEquals(2, workers.waiting.size)
    }

    @Test
    fun `a request that is too large fails without being read`() {
        val filler = "x".repeat(ConnectionsDoor.MAX_CALL)
        val large = """{"block":"weather","operation":"forecast","params":{"days":3,"more":"$filler"}}"""
        door.call(platform, "1", large, reply)
        door.get(platform, "2", large, reply)
        workers.runAll()
        assertEquals(listOf(failed, failed), replies)
        assertEquals(emptyList<Any>(), broker.asked)
    }

    @Test
    fun `a request that can't be read fails`() {
        val unreadable = listOf(
            "",
            "weather",
            "[]",
            "null",
            """{"block":"weather","operation":"forecast"}""",
            """{"block":"weather","operation":"forecast","params":[]}""",
            """{"block":"weather","operation":"forecast","params":{},"app":"notes"}""",
            """{"block":"weather","operation":"forecast","params":{}}{}""",
            address,
        )
        unreadable.forEachIndexed { at, request -> door.call(platform, "call $at", request, reply) }
        val noAddress = listOf(
            "",
            """{"url":"https://data.example.org/v1/items"}""",
            """{"url":"https://data.example.org/v1/items","addresses":"https://data.example.org/v1/"}""",
            """{"url":"https://data.example.org/v1/items","addresses":[],"method":"POST"}""",
            weather,
        )
        noAddress.forEachIndexed { at, request -> door.get(platform, "get $at", request, reply) }
        workers.runAll()
        assertEquals(List(unreadable.size + noAddress.size) { failed }, replies)
        assertEquals(emptyList<Any>(), broker.asked)
    }

    @Test
    fun `a request without an id or a text fails`() {
        door.call(platform, null, weather, reply)
        door.call(platform, "1", null, reply)
        door.call(platform, "x".repeat(101), weather, reply)
        door.get(platform, null, address, reply)
        door.get(platform, "2", null, reply)
        workers.runAll()
        assertEquals(List(5) { failed }, replies)
        assertEquals(emptyList<Any>(), broker.asked)
    }

    @Test
    fun `a request without a place for the reply is not asked`() {
        door.call(platform, "1", weather, null)
        workers.runAll()
        assertEquals(emptyList<Any>(), broker.asked)
    }

    @Test
    fun `whatever goes wrong in the broker is one failed reply`() {
        broker.problem = IllegalStateException("something of the request")
        door.call(platform, "1", weather, reply)
        workers.runAll()
        assertEquals(listOf(failed), replies)
    }

    @Test
    fun `an answer that is too long fails and is not cut`() {
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive("x".repeat(ConnectionsDoor.MAX_CALL)))
        door.call(platform, "1", weather, reply)
        // The longest answer to a get is longer than that to a call.
        door.get(platform, "2", address, reply)
        workers.runAll()
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive("x".repeat(ConnectionsDoor.MAX_GET_ANSWER)))
        door.get(platform, "3", address, reply)
        workers.runAll()
        assertEquals(3, replies.size)
        assertEquals(failed, replies[0])
        assertTrue(replies[1].startsWith("""{"status":"ok","data":"xxx"""))
        assertEquals(failed, replies[2])
    }

    @Test
    fun `an id that is still under way fails, and the first request keeps its answer`() {
        broker.answer = ConnectionReply(ConnectionStatus.OFFLINE)
        door.call(platform, "1", weather, reply)
        door.call(platform, "1", weather, reply)
        assertEquals(listOf(failed), replies)
        workers.runAll()
        assertEquals(listOf(failed, """{"status":"offline"}"""), replies)
        // Nothing is remembered of a request that was answered.
        door.call(platform, "1", weather, reply)
        workers.runAll()
        assertEquals(listOf(failed, """{"status":"offline"}""", """{"status":"offline"}"""), replies)
        assertEquals(2, broker.asked.size)
    }

    @Test
    fun `more requests at once than the door takes fail`() {
        repeat(16) { door.call(platform, "$it", weather, reply) }
        assertEquals(emptyList<String>(), replies)
        door.call(platform, "one more", weather, reply)
        assertEquals(listOf(failed), replies)
        workers.runAll()
        assertEquals(17, replies.size)
        assertEquals(16, broker.asked.size)
    }

    @Test
    fun `a cancelled request ends its asking and gets one failed reply`() {
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive(1))
        door.call(platform, "1", weather, reply)
        door.call(platform, "2", weather, reply)
        door.cancel(stranger, "1")
        door.cancel(platform, "2")
        door.cancel(platform, "never asked")
        door.cancel(platform, null)
        workers.runAll()
        assertEquals(listOf("""{"status":"ok","data":1}""", failed), replies)
        assertEquals(listOf(false, true), broker.askings.map { it.isCancelled })
    }

    @Test
    fun `closing ends what is under way, and each request still gets its one reply`() {
        door.call(platform, "1", weather, reply)
        door.call(platform, "2", weather, reply)
        door.close()
        assertTrue(workers.isShutdown)
        workers.runAll()
        assertEquals(listOf(failed, failed), replies)
        assertEquals(listOf(true, true), broker.askings.map { it.isCancelled })
    }

    @Test
    fun `an asking tells whoever listens that it was cancelled, also afterwards`() {
        val asking = Asking()
        var ended = 0
        asking.onCancel { ended++ }
        assertFalse(asking.isCancelled)
        asking.cancel()
        asking.cancel()
        assertEquals(1, ended)
        asking.onCancel { ended++ }
        assertEquals(2, ended)
        assertTrue(asking.isCancelled)
    }

    /** Answers the same to everything, and writes down what it was asked. */
    private class Scripted : Broker {
        var answer = ConnectionReply(ConnectionStatus.FAILED)
        var problem: Exception? = null
        val asked = mutableListOf<Any>()
        val askings = mutableListOf<Asking>()

        override fun call(request: BlockRequest, asking: Asking) = answer(request, asking)

        override fun get(request: WebRequest, asking: Asking) = answer(request, asking)

        private fun answer(request: Any, asking: Asking): ConnectionReply {
            asked += request
            askings += asking
            problem?.let { throw it }
            return answer
        }
    }

    /** Runs nothing until the test says so, as if every thread were busy. */
    private class Later : AbstractExecutorService() {
        val waiting = ArrayDeque<Runnable>()
        private var closed = false

        override fun execute(command: Runnable) {
            waiting += command
        }

        fun runAll() {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
        }

        override fun shutdown() {
            closed = true
        }

        override fun shutdownNow(): List<Runnable> = emptyList<Runnable>().also { closed = true }

        override fun isShutdown() = closed

        override fun isTerminated() = closed

        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }
}
