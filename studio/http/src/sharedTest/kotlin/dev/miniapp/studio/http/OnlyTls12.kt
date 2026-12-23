package dev.miniapp.studio.http

import java.net.InetAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** A server that is behind the times. */
class OnlyTls12(private val real: SSLSocketFactory) : SSLSocketFactory() {
    private fun Socket.limited() = apply { (this as SSLSocket).enabledProtocols = arrayOf("TLSv1.2") }

    override fun getDefaultCipherSuites(): Array<String> = real.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = real.supportedCipherSuites
    override fun createSocket(s: Socket, host: String?, port: Int, autoClose: Boolean) =
        real.createSocket(s, host, port, autoClose).limited()
    override fun createSocket(host: String, port: Int) = real.createSocket(host, port).limited()
    override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) =
        real.createSocket(host, port, local, localPort).limited()
    override fun createSocket(host: InetAddress, port: Int) = real.createSocket(host, port).limited()
    override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int) =
        real.createSocket(host, port, local, localPort).limited()
}
