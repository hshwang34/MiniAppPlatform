package dev.miniapp.studio.http

import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.PairingToken
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/** Real TLS against a real server. Runs on the JVM, and on Android with Android's own TLS. */
class HttpBuilderDoorTest {
    @get:Rule
    val limit: Timeout = Timeout.seconds(30)

    private val open = mutableListOf<AutoCloseable>()
    private val token = PairingToken(CODE)

    @After
    fun close() = open.forEach { it.close() }

    private fun server(answers: Dispatcher? = null) = MockWebServer().also {
        open += it
        if (answers != null) it.dispatcher = answers
    }

    private fun answer(block: (RecordedRequest) -> MockResponse) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) = block(request)
    }

    private suspend fun assertNotPaired(call: suspend () -> Unit) {
        try {
            call()
        } catch (_: BuilderProblem.NotPaired) {
            return
        }
        throw AssertionError("Expected to be unpaired")
    }

    @Test
    fun aNewCodePairsAndThenTheTokenIsUsed() = runBlocking {
        val certificate = newCertificate()
        val server = server(ServiceAnswers(CODE, certificate))
        val (door, known) = server.startSecurely(certificate)
        val answer = door.meet(token)
        assertEquals(known, (answer as DoorAnswer.Proven).builder)

        val hello = server.takeRequest()
        assertEquals("POST /v1/hello HTTP/1.1", hello.requestLine)
        assertNull(hello.headers["Authorization"])
        assertTrue(CODE !in "${hello.headers} ${hello.body?.utf8()}")

        assertTrue(door.connect { answer.builder }.status().isScripted)
        assertEquals("Bearer $CODE", server.takeRequest().headers["Authorization"])
        assertTrue(door.check(answer.builder) is DoorAnswer.Proven)
    }

    @Test
    fun everyHelloHasANewNumber() = runBlocking {
        val certificate = newCertificate()
        val server = server(ServiceAnswers(CODE, certificate))
        val (door) = server.startSecurely(certificate)
        repeat(3) { door.meet(token) }
        assertEquals(3, List(3) { server.takeRequest().nonce() }.toSet().size)
    }

    @Test
    fun anotherCodeIsNotProven() = runBlocking {
        val certificate = newCertificate()
        val (door) = server(ServiceAnswers(OTHER_CODE, certificate)).startSecurely(certificate)
        assertEquals(DoorAnswer.OtherCode, door.meet(token))
    }

    @Test
    fun anImpostorThatPassesHelloOnGetsNothing() = runBlocking {
        // It asks the real service, which gives a good proof for its own certificate.
        val real = newCertificate()
        val impostor = server(ServiceAnswers(CODE, real))
        val (door) = impostor.startSecurely(newCertificate())
        assertEquals(DoorAnswer.OtherCode, door.meet(token))
        assertEquals(1, impostor.requestCount)
        assertNull(impostor.takeRequest().headers["Authorization"])
    }

    /** The port changes hands after pairing. Nothing may be sent, not even a request without a token. */
    @Test
    fun anotherCertificateIsRefusedBeforeAnythingIsSent() = runBlocking {
        val certificate = newCertificate()
        val real = server(ServiceAnswers(CODE, certificate))
        val (_, known) = real.startSecurely(certificate)
        val impostor = server(answer { MockResponse(200, body = "{}") })
        impostor.startSecurely(newCertificate())
        val cable = Cable(real.port).also { open += it }
        val door = HttpBuilderDoor("https://127.0.0.1:${cable.port}")
        val connection = door.connect { known }
        connection.status()

        cable.plugInto(impostor.port)
        assertEquals(DoorAnswer.OtherCode, door.check(known))
        assertNotPaired { connection.status() }
        assertNotPaired { connection.start("request-1", "My year") }
        assertNotPaired { connection.file("f_" + "a".repeat(32), 10) }
        assertNotPaired { connection.events("p_1", 0).toList() }
        assertEquals(0, impostor.requestCount)

        // The real one goes on without a new code.
        cable.plugInto(real.port)
        assertTrue(door.check(known) is DoorAnswer.Proven)
    }

    /** The service ends a connection after a few idle seconds, and the phone still has it in its pool. */
    @Test
    fun aConnectionThatEndedWhileIdleIsNotNoticed() = runBlocking {
        val certificate = newCertificate()
        val event = """{"type":"progress","id":1,"step":"building","text":"One"}"""
        val server = server(
            answer { request ->
                when (request.url.encodedPath.substringAfterLast('/')) {
                    "status" -> ServiceAnswers(CODE, certificate).dispatch(request)
                    "events" -> MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
                        .body("data: $event\n\n").build()
                    "projects" -> MockResponse(202, body = """{"projectId":"p_1","lastEventId":1}""")
                    else -> MockResponse(200, body = "file")
                }
            },
        )
        val (_, known) = server.startSecurely(certificate)
        val cable = Cable(server.port).also { open += it }
        val connection = HttpBuilderDoor("https://127.0.0.1:${cable.port}").connect { known }
        val calls = listOf<suspend () -> Unit>(
            { connection.file("f_" + "a".repeat(32), 10) },
            { connection.start("request-1", "My year") },
            { assertEquals(1, connection.events("p_1", 0).first().id) },
        )
        for (call in calls) {
            connection.status()
            cable.plugInto(server.port)
            delay(100)
            call()
        }
        // Each arrived once.
        assertEquals(2 * calls.size, server.requestCount)
    }

    /** Sending again is only for a connection that was already dead, so this must not go on for ever. */
    @Test
    fun aServiceThatNeverAnswersIsReported() = runBlocking {
        val certificate = newCertificate()
        val server = server(
            answer {
                MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
            },
        )
        val (door, known) = server.startSecurely(certificate)
        val problem = runCatching { door.connect { known }.start("request-1", "My year") }.exceptionOrNull()
        assertTrue("$problem", problem is BuilderProblem.Unreachable)
        assertEquals(1, server.requestCount)
    }

    /** Hello accepts any certificate. What it opened must not help a later connection past the check. */
    @Test
    fun aSessionFromHelloIsNeverContinued() = runBlocking {
        val impostor = server(ServiceAnswers(CODE, newCertificate()))
        val (door) = impostor.startSecurely(newCertificate())
        val paired = KnownBuilder(token, newCertificate().print())
        repeat(3) {
            assertEquals(DoorAnswer.OtherCode, door.meet(token))
            assertNotPaired { door.connect { paired }.status() }
        }
        // Three times hello, and nothing else.
        assertEquals(3, impostor.requestCount)
    }

    @Test
    fun aRefusedTokenMeansUnpaired() = runBlocking {
        val certificate = newCertificate()
        val (door, known) = server(ServiceAnswers(OTHER_CODE, certificate)).startSecurely(certificate)
        assertNotPaired { door.connect { known }.status() }
        assertEquals(DoorAnswer.OtherCode, door.check(known))
        assertNotPaired { door.connect { null }.status() }
    }

    @Test
    fun aComputerThatIsNotThereIsNotAReasonForANewCode() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val door = HttpBuilderDoor("https://127.0.0.1:$port")
        assertEquals(DoorAnswer.NotFound, door.meet(token))
        assertEquals(DoorAnswer.NotFound, door.check(KnownBuilder(token, "print")))
    }

    /** With the cable in and the builder stopped, `adb` takes the connection and ends it at once. */
    @Test
    fun aConnectionThatEndsAtOnceIsNotAReasonForANewCode() = runBlocking {
        for (reset in listOf(false, true)) {
            val door = HttpBuilderDoor("https://127.0.0.1:${rawServer(null, reset)}")
            assertEquals("reset: $reset", DoorAnswer.NotFound, door.meet(token))
            assertEquals("reset: $reset", DoorAnswer.NotFound, door.check(KnownBuilder(token, "print")))
        }
    }

    @Test
    fun anAnswerThatIsNotTlsIsSomethingElse() = runBlocking {
        val door = HttpBuilderDoor("https://127.0.0.1:${rawServer("HTTP/1.1 400 Bad Request\r\n\r\n")}")
        assertEquals(DoorAnswer.SomethingElse, door.meet(token))
        assertEquals(DoorAnswer.SomethingElse, door.check(KnownBuilder(token, "print")))
    }

    private fun rawServer(text: String?, reset: Boolean = false): Int {
        val socket = ServerSocket(0).also { open += it }
        thread(isDaemon = true) {
            while (!socket.isClosed) runCatching {
                socket.accept().use {
                    if (reset) it.setSoLinger(true, 0)
                    it.getInputStream().read(ByteArray(4_096))
                    if (text != null) it.getOutputStream().write(text.encodeToByteArray())
                }
            }
        }
        return socket.localPort
    }

    @Test
    fun helloFollowsNoRedirectAndReadsNoOddAnswer() = runBlocking {
        for (response in listOf(
            MockResponse.Builder().code(307).addHeader("Location", "/v1/projects").build(),
            MockResponse(404),
            MockResponse(200, body = "hello"),
            MockResponse(200, body = """{"proof":"${"x".repeat(2_000)}"}"""),
        )) {
            val server = server(answer { response })
            val (door) = server.startSecurely(newCertificate())
            assertEquals(DoorAnswer.SomethingElse, door.meet(token))
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun helloWaitsWhenTheServiceIsBusy() = runBlocking {
        val certificate = newCertificate()
        val service = ServiceAnswers(CODE, certificate)
        var busy = true
        val (door) = server(
            answer { request ->
                if (busy) MockResponse(429).also { busy = false } else service.dispatch(request)
            },
        ).startSecurely(certificate)
        assertTrue(door.meet(token) is DoorAnswer.Proven)
    }

    @Test
    fun anOlderTlsVersionIsRefused() = runBlocking {
        val certificate: HeldCertificate = newCertificate()
        val server = server(ServiceAnswers(CODE, certificate))
        val factory = HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory()
        server.useHttps(OnlyTls12(factory))
        server.start()
        val door = HttpBuilderDoor("https://127.0.0.1:${server.port}")
        assertTrue(door.meet(token) !is DoorAnswer.Proven)
        assertTrue(door.check(KnownBuilder(token, certificate.print())) !is DoorAnswer.Proven)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun disconnectingEndsAnOpenStream() = runBlocking {
        val certificate = newCertificate()
        val server = server(
            answer {
                MockResponse.Builder().addHeader("Content-Type", "text/event-stream")
                    .body(": wait\n".repeat(10_000)).throttleBody(100, 1, TimeUnit.SECONDS).build()
            },
        )
        val (door, known) = server.startSecurely(certificate)
        coroutineScope {
            val opened = CompletableDeferred<Unit>()
            val reading = async {
                runCatching { door.connect { known }.events("p_1", 0) { opened.complete(Unit) }.collect() }
            }
            opened.await()
            door.disconnect()
            assertTrue(reading.await().exceptionOrNull() is BuilderProblem.Unreachable)
        }
    }
}
