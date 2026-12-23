package dev.miniapp.studio.http

import dev.miniapp.studio.connection.BuilderProblem
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.Proxy
import java.net.SocketException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLProtocolException
import javax.net.ssl.X509TrustManager
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.TlsVersion

private val thisDevice = setOf("127.0.0.1", "localhost", "::1")

internal fun builderAddress(address: String): HttpUrl = address.toHttpUrl().also {
    require(it.isHttps && it.host in thisDevice) { "The builder must be reached with HTTPS through this device's own address" }
}

/**
 * A client that connects only where [trust] agrees during the TLS handshake. Every call makes a new `SSLContext`,
 * so that no client can resume a session that another one, with other rules, has opened.
 */
internal fun secureClient(trust: X509TrustManager): OkHttpClient.Builder {
    val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    return OkHttpClient.Builder()
        .sslSocketFactory(tls.socketFactory, trust)
        // The certificate as a whole is what counts, not the name in it.
        .hostnameVerifier { _, _ -> true }
        .connectionSpecs(listOf(ConnectionSpec.Builder(ConnectionSpec.RESTRICTED_TLS).tlsVersions(TlsVersion.TLS_1_3).build()))
        .protocols(listOf(Protocol.HTTP_1_1))
        // A redirect could carry the request to another place.
        .followRedirects(false)
        .followSslRedirects(false)
        // Sending again is for the caller to decide, with the same request ID.
        .retryOnConnectionFailure(false)
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
}

/** Accepts one certificate and nothing else, whatever its dates or its issuer. */
internal class OnlyThisCertificate(private val fingerprint: String) : ServerTrust() {
    override fun check(certificate: X509Certificate) {
        if (!sameText(fingerprint(certificate), fingerprint)) throw WrongCertificate()
    }
}

/** Only for [Hello], which finds out afterwards whose certificate it is, and sends no secret before. */
internal class AnyCertificate : ServerTrust() {
    override fun check(certificate: X509Certificate) = Unit
}

internal abstract class ServerTrust : X509TrustManager {
    abstract fun check(certificate: X509Certificate)

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        check(chain?.firstOrNull() ?: throw CertificateException("No certificate"))

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("This is not a server")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

internal class WrongCertificate : CertificateException("Not the certificate of the paired builder")

/**
 * What a failed call means. Only a certificate that this app itself refused ends the pairing. A handshake can also
 * break off because the builder isn't running while the cable is connected, and that is no reason for a new code.
 */
internal fun problem(failure: Throwable?): BuilderProblem {
    val causes = generateSequence(failure) { it.cause }.take(10).toList()
    // Goes by the kinds, because Android and the JVM have different words for the same thing.
    val lost = causes.any { it is EOFException || it is SocketException || it is InterruptedIOException }
    return when {
        causes.any { it is WrongCertificate } -> BuilderProblem.NotPaired()
        !lost && causes.any { it is SSLProtocolException || it.javaClass == SSLException::class.java } ->
            BuilderProblem.NotTheBuilder("The answer was not TLS 1.3", failure)
        else -> BuilderProblem.Unreachable("The builder didn't answer", failure)
    }
}
