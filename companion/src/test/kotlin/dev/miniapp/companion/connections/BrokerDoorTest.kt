package dev.miniapp.companion.connections

import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionStatus
import dev.miniapp.connections.door.ConnectionsDoor
import dev.miniapp.connections.door.WebRequest
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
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
    private val timer = Alarm()
    private val broker = Scripted()

    /** The time of the test, which goes on only when the door pauses. */
    private var clock = 1_000L
    private val pauses = mutableListOf<Long>()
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
        timer,
        now = { clock },
        pause = {
            pauses += it
            clock += it
        },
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
        val problems = listOf(IllegalStateException("something of the request"), OutOfMemoryError(), StackOverflowError(), Error())
        for ((at, problem) in problems.withIndex()) {
            broker.problem = problem
            door.call(platform, "$at", weather, reply)
            workers.runAll()
        }
        assertEquals(problems.map { failed }, replies)
        // The door still works afterwards, and remembers none of them.
        broker.problem = null
        door.call(platform, "0", weather, reply)
        workers.runAll()
        assertEquals(problems.size + 1, replies.size)
    }

    @Test
    fun `an answer that can't be written as JSON is one failed reply`() {
        // The reader lets these through as numbers, and the writer then refuses them.
        for ((at, text) in listOf("[1e400]", "[NaN]", "{\"a\":-1e999}").withIndex()) {
            val unwritable = try {
                Json.parseToJsonElement(text)
            } catch (_: SerializationException) {
                continue
            }
            broker.answer = ConnectionReply(ConnectionStatus.OK, unwritable)
            door.get(platform, "$at", address, reply)
            workers.runAll()
            assertEquals(text, failed, replies.last())
        }
        assertEquals(broker.asked.size, replies.size)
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
    fun `a cancelled request is answered at once, and is not asked when it still waited`() {
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive(1))
        door.call(platform, "1", weather, reply)
        door.call(platform, "2", weather, reply)
        door.cancel(stranger, "1")
        door.cancel(platform, "2")
        door.cancel(platform, "2")
        door.cancel(platform, "never asked")
        door.cancel(platform, null)
        assertEquals(listOf(failed), replies)
        workers.runAll()
        assertEquals(listOf(failed, """{"status":"ok","data":1}"""), replies)
        assertEquals(1, broker.asked.size)
    }

    @Test
    fun `a request that is cancelled while it is asked ends its asking, and its late answer is dropped`() {
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive(1))
        broker.whileAsking = { door.cancel(platform, "1") }
        door.call(platform, "1", weather, reply)
        workers.runAll()
        assertEquals(listOf(failed), replies)
        assertEquals(listOf(true), broker.askings.map { it.isCancelled })
    }

    @Test
    fun `a request has ten seconds from its arrival, also while it waits for a thread`() {
        door.call(platform, "1", weather, reply)
        door.get(platform, "2", address, reply)
        assertEquals(listOf(10_000L, 10_000L), timer.waiting.map { it.first })
        timer.ring()
        assertEquals(listOf(failed, failed), replies)
        // Their places are free again, and the threads that take them up later ask nothing.
        repeat(16) { door.call(platform, "next $it", weather, reply) }
        assertEquals(2, replies.size)
        workers.runAll()
        assertEquals(16, broker.asked.size)
        assertEquals(18, replies.size)
    }

    @Test
    fun `a request whose asking hangs is answered when its time is up, once`() {
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive(1))
        broker.whileAsking = { timer.ring() }
        door.call(platform, "1", weather, reply)
        workers.runAll()
        assertEquals(listOf(failed), replies)
        assertEquals(listOf(true), broker.askings.map { it.isCancelled })
    }

    @Test
    fun `an answered request takes its deadline back`() {
        door.call(platform, "1", weather, reply)
        workers.runAll()
        assertEquals(emptyList<Any>(), timer.waiting)
        assertEquals(1, timer.takenBack)
        assertEquals(listOf(false), broker.askings.map { it.isCancelled })
    }

    @Test
    fun `long replies are handed over one after the other, with a pause between them`() {
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive("x".repeat(BrokerDoor.SHORT)))
        repeat(3) { door.get(platform, "$it", address, reply) }
        workers.runAll()
        assertEquals(3, replies.size)
        // The first goes at once. Each of the others waits until the one before had its time.
        assertEquals(listOf(BrokerDoor.SPACING_MILLIS, BrokerDoor.SPACING_MILLIS), pauses)
        // Later, nothing has to wait.
        clock += 60_000
        door.get(platform, "later", address, reply)
        workers.runAll()
        assertEquals(2, pauses.size)
    }

    @Test
    fun `short replies never wait`() {
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive("x".repeat(BrokerDoor.SHORT)))
        door.get(platform, "long", address, reply)
        workers.runAll()
        broker.answer = ConnectionReply(ConnectionStatus.OK, JsonPrimitive("x".repeat(BrokerDoor.SHORT - 100)))
        repeat(5) { door.call(platform, "$it", weather, reply) }
        door.call(platform, "unreadable", "{", reply)
        workers.runAll()
        assertEquals(7, replies.size)
        assertEquals(emptyList<Long>(), pauses)
    }

    @Test
    fun `closing answers what is under way, and nothing is asked afterwards`() {
        door.call(platform, "1", weather, reply)
        door.call(platform, "2", weather, reply)
        door.close()
        assertEquals(listOf(failed, failed), replies)
        assertTrue(workers.isShutdown)
        assertTrue(timer.closed)
        workers.runAll()
        assertEquals(emptyList<Any>(), broker.asked)
        assertEquals(2, replies.size)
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
        var problem: Throwable? = null
        var whileAsking: () -> Unit = {}
        val asked = mutableListOf<Any>()
        val askings = mutableListOf<Asking>()

        override fun call(request: BlockRequest, asking: Asking) = answer(request, asking)

        override fun get(request: WebRequest, asking: Asking) = answer(request, asking)

        private fun answer(request: Any, asking: Asking): ConnectionReply {
            asked += request
            askings += asking
            whileAsking()
            problem?.let { throw it }
            return answer
        }
    }

    /** Rings only when the test says so. */
    private class Alarm : Timer {
        val waiting = mutableListOf<Pair<Long, () -> Unit>>()
        var takenBack = 0
        var closed = false

        override fun after(millis: Long, action: () -> Unit): () -> Unit {
            val set = millis to action
            waiting += set
            return { if (waiting.remove(set)) takenBack++ }
        }

        fun ring() {
            val due = waiting.toList()
            waiting.clear()
            due.forEach { it.second() }
        }

        override fun close() {
            closed = true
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
