package dev.miniapp.companion.connections

import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.SocketFactory
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/** An answer as a service sends it. */
internal fun json(body: String, code: Int = 200): MockResponse.Builder =
    MockResponse.Builder().code(code).addHeader("Content-Type", "application/json; charset=utf-8").body(body)

/**
 * Stands in for the internet. Names lead to addresses, and addresses to servers on this computer. Every name that
 * was looked up and every address that anyone tried to reach is written down. An address without a server here is
 * refused, so no test can reach the real internet, whatever it asks for.
 */
internal class MadeUpInternet : AutoCloseable {
    /** Names that were looked up, in order. */
    val lookedUp = CopyOnWriteArrayList<String>()

    /** Addresses that a connection was tried to, in order. */
    val reached = CopyOnWriteArrayList<String>()

    private val names = HashMap<String, List<InetAddress>>()
    private val ports = HashMap<String, Int>()
    private val servers = ArrayList<MockWebServer>()
    private val certificate =
        HeldCertificate.Builder().apply { SECURE_NAMES.forEach(::addSubjectAlternativeName) }.build()

    /** As good as the other, but for a name that no test asks for: what a device has that is not the service. */
    private val ofAnother = HeldCertificate.Builder().addSubjectAlternativeName("someone-else.test").build()
    private val trusting = HandshakeCertificates.Builder()
        .addTrustedCertificate(certificate.certificate)
        .addTrustedCertificate(ofAnother.certificate)
        .build()

    val resolver = Dns { name ->
        lookedUp += name
        names[name] ?: throw UnknownHostException(name)
    }

    val sockets: SocketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                val asked = endpoint as InetSocketAddress
                val address = asked.address.hostAddress
                reached += address
                val port = ports["$address ${asked.port}"] ?: throw ConnectException(
                    "Nothing stands in for this address.",
                )
                super.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), timeout)
            }
        }

        override fun createSocket(host: String, port: Int): Socket = throw UnsupportedOperationException()

        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket =
            throw UnsupportedOperationException()

        override fun createSocket(host: InetAddress, port: Int): Socket = throw UnsupportedOperationException()

        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket =
            throw UnsupportedOperationException()
    }

    /** Says where [name] leads, without a server there. */
    fun name(name: String, vararg addresses: String) {
        names[name] = addresses.map(InetAddress::getByName)
    }

    /**
     * A server that answers for [name] at [addresses], with HTTPS on port 443 unless [plain]. Its certificate is
     * good for every name in [SECURE_NAMES], unless it is [someoneElse], whose certificate names another host.
     */
    fun server(
        name: String?,
        vararg addresses: String,
        plain: Boolean = false,
        someoneElse: Boolean = false,
    ): MockWebServer {
        val server = MockWebServer()
        val shown = if (someoneElse) ofAnother else certificate
        if (!plain) server.useHttps(HandshakeCertificates.Builder().heldCertificate(shown).build().sslSocketFactory())
        server.start()
        servers += server
        if (name != null) name(name, *addresses)
        for (address in addresses) ports["$address ${if (plain) 80 else 443}"] = server.port
        return server
    }

    fun client(seconds: Long = GuardedClient.SECONDS) =
        GuardedClient(resolver, sockets, trusting.sslSocketFactory() to trusting.trustManager, seconds)

    override fun close() = servers.forEach(MockWebServer::close)

    companion object {
        // Public addresses that stand in for services. No connection to them is ever made: see above.
        const val SERVICE = "45.0.0.10"
        const val OTHER = "45.0.0.20"
        const val PLAIN = "45.0.0.30"
        const val SEARCH = "45.0.0.40"
        const val PRIVATE = "10.1.2.3"

        val SECURE_NAMES = listOf(
            "api.open-meteo.com",
            "geocoding-api.open-meteo.com",
            "api.service.test",
            "other.test",
            "inside.service.test",
            "rebound.service.test",
            "data.example.org",
            "127.0.0.1",
        )
    }
}
