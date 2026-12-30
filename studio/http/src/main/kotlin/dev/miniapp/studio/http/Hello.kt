package dev.miniapp.studio.http

import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.ContractJson
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.PairingToken
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * The first connection to a builder. It accepts any certificate, so it can send nothing but a random number, and
 * it is used for one question and then thrown away. See "The first connection" in the contract.
 */
internal class Hello(base: HttpUrl) {
    private val url = base.newBuilder().encodedPath("/v1/hello").build()

    /** Only the tests use it from outside, to show that it refuses everything else. */
    internal fun client(): OkHttpClient = secureClient(AnyCertificate())
        .callTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .addInterceptor { chain ->
            val request = chain.request()
            val isHello = request.url == url && request.method == "POST" && request.body is Nonce &&
                request.headers.size == 0
            if (!isHello) throw IOException("This connection is only for hello")
            chain.proceed(request)
        }
        // Behind the handshake, so this is the certificate of the connection that carries the answer.
        .addNetworkInterceptor { chain ->
            val session = (chain.connection()?.socket() as? SSLSocket)?.session
            val certificate = session?.peerCertificates?.firstOrNull() as? X509Certificate
                ?: throw IOException("The connection has no certificate")
            chain.request().tag(Shown::class.java)?.certificate = certificate
            chain.proceed(chain.request())
        }
        .build()

    suspend fun meet(token: PairingToken): DoorAnswer {
        val client = client()
        try {
            repeat(TRIES) { round ->
                // The service has a limit that ends within a second.
                if (round > 0) delay(1.seconds)
                ask(client, token)?.let { return it }
            }
            return DoorAnswer.NotFound
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    /** Null when the service has too much to do. */
    private suspend fun ask(client: OkHttpClient, token: PairingToken): DoorAnswer? {
        val nonce = encode(ByteArray(32).also(SecureRandom()::nextBytes))
        val shown = Shown()
        val request = Request.Builder().url(url).tag(Shown::class.java, shown).post(Nonce(nonce)).build()
        return try {
            client.newCall(request).answer { response ->
                when (response.code) {
                    200 -> judge(response, token, nonce, checkNotNull(shown.certificate))
                    429 -> null
                    else -> DoorAnswer.SomethingElse
                }
            }
        } catch (_: BuilderProblem.NotTheBuilder) {
            DoorAnswer.SomethingElse
        } catch (_: BuilderProblem.Refused) {
            // The answer was too long.
            DoorAnswer.SomethingElse
        } catch (_: BuilderProblem) {
            DoorAnswer.NotFound
        }
    }

    private fun judge(
        response: Response,
        token: PairingToken,
        nonce: String,
        certificate: X509Certificate,
    ): DoorAnswer {
        val proof = try {
            ContractJson.decodeFromString<Proof>(response.bytes(MAX_ANSWER_BYTES).decodeToString()).proof
        } catch (_: IllegalArgumentException) {
            return DoorAnswer.SomethingElse
        }
        val fingerprint = fingerprint(certificate)
        return if (proves(proof, token, nonce, fingerprint)) DoorAnswer.Proven(KnownBuilder(token, fingerprint))
        else DoorAnswer.OtherCode
    }

    /** Travels with one request and comes back with the certificate of the connection that it went over. */
    private class Shown {
        @Volatile var certificate: X509Certificate? = null
    }

    /** The only thing that this client can send. */
    private class Nonce(nonce: String) : RequestBody() {
        private val json = """{"nonce":"$nonce"}""".encodeToByteArray()
        override fun contentType() = "application/json".toMediaType()
        override fun contentLength() = json.size.toLong()
        override fun writeTo(sink: BufferedSink) {
            sink.write(json)
        }
    }

    @Serializable
    private class Proof(val proof: String)

    private companion object {
        const val TRIES = 3
        const val MAX_ANSWER_BYTES = 1_024L
    }
}
