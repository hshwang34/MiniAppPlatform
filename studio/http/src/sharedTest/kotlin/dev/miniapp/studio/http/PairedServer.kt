package dev.miniapp.studio.http

import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.PairingToken
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Protocol
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/** From the contract's examples. */
const val CODE = "KVNV6B6NH0X5ARWE8GYMGM2J6S7"
const val OTHER_CODE = "010ME70MZS3JVVB8S6G8NBVP4V8"

/** As the service makes them. It says nothing about who signed it, and its dates are long past. */
fun newCertificate(): HeldCertificate = HeldCertificate.Builder().commonName("miniapp-builder").ecdsa256()
    .validityInterval(0, TimeUnit.DAYS.toMillis(1)).build()

private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

/** Written again here, so that the tests don't trust the code that they test. */
fun HeldCertificate.print(): String =
    base64Url.encode(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))

fun prove(code: String, nonce: String, certificate: HeldCertificate): String = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(code.encodeToByteArray(), "HmacSHA256"))
    base64Url.encode(doFinal("miniapp-builder:hello:v1:$nonce:${certificate.print()}".encodeToByteArray()))
}

fun MockWebServer.startSecurely(certificate: HeldCertificate, port: Int = 0): Pair<HttpBuilderDoor, KnownBuilder> {
    useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory())
    protocols = listOf(Protocol.HTTP_1_1)
    start(port)
    return HttpBuilderDoor("https://127.0.0.1:${this.port}") to KnownBuilder(PairingToken(CODE), certificate.print())
}

fun RecordedRequest.nonce(): String =
    Regex("""\{"nonce":"([A-Za-z0-9_-]{43})"\}""").matchEntire(body!!.utf8())!!.groupValues[1]

/** Answers like the service that has [code] and [certificate]. */
class ServiceAnswers(private val code: String, private val certificate: HeldCertificate) : Dispatcher() {
    override fun dispatch(request: RecordedRequest): MockResponse = when {
        request.url.encodedPath == "/v1/hello" ->
            MockResponse(200, body = """{"proof":"${prove(code, request.nonce(), certificate)}"}""")
        request.headers["Authorization"] != "Bearer $code" ->
            MockResponse(401, body = """{"error":{"code":"unauthorized","message":"For a log"}}""")
        else -> MockResponse(200, body = """{"service":"miniapp-builder","apiVersion":1,"agent":"scripted"}""")
    }
}
