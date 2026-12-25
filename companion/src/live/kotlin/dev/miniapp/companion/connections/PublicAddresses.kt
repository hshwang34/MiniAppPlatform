package dev.miniapp.companion.connections

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns

/** A name that leads somewhere that is not on the public internet. Not the same as a name that wasn't found. */
internal class NotPublic : UnknownHostException("The name has an address that is not public.")

/**
 * Refuses a name when any of its addresses is not public. One private address among several is enough, because the
 * client may pick any of them. What it returns is what the client then connects to: the name is not looked up twice.
 */
internal class PublicOnly(private val system: Dns) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val found = system.lookup(hostname)
        if (found.isEmpty() || !found.all(::isPublic)) throw NotPublic()
        return found
    }
}

/**
 * False for every address that can lead into this phone, its network or the network of its carrier, and for those
 * that are set aside and belong to nobody: loopback, private, link-local, shared, multicast, examples and reserved.
 *
 * What it can't tell: with IPv6 a device at home, such as a printer, may have a public address of its own, and a
 * hostile name could lead there. Such a device has no certificate for that name, so the connection ends before any
 * request is sent. That check, and not this table, is what stops it.
 */
internal fun isPublic(address: InetAddress): Boolean {
    val bytes = address.address.map { it.toInt() and 0xff }
    return when (bytes.size) {
        4 -> isPublic4(bytes)
        16 -> isPublic6(bytes)
        else -> false
    }
}

private fun isPublic4(bytes: List<Int>): Boolean {
    val (first, second, third) = bytes
    return when {
        first == 0 || first == 10 || first == 127 -> false // this network, private, loopback
        first == 100 && second in 64..127 -> false // shared by a carrier's customers
        first == 169 && second == 254 -> false // link-local, where cloud computers keep their secrets
        first == 172 && second in 16..31 -> false // private
        first == 192 && second == 0 && (third == 0 || third == 2) -> false // protocol assignments, examples
        first == 192 && second == 88 && third == 99 -> false // the old way from IPv6 into IPv4
        first == 192 && second == 168 -> false // private
        first == 198 && second in 18..19 -> false // benchmarks
        first == 198 && second == 51 && third == 100 -> false // examples
        first == 203 && second == 0 && third == 113 -> false // examples
        first >= 224 -> false // multicast, reserved, broadcast
        else -> true
    }
}

private fun isPublic6(bytes: List<Int>): Boolean {
    val groups = List(8) { (bytes[2 * it] shl 8) or bytes[2 * it + 1] }
    val inside = bytes.subList(12, 16)
    return when {
        // An IPv4 address that a carrier without IPv4 reaches through its gateway. It counts as that address.
        groups[0] == 0x64 && groups[1] == 0xff9b && groups.subList(2, 6).all { it == 0 } -> isPublic4(inside)
        // An IPv4 address written as IPv6. Java already hands these over as IPv4.
        groups.subList(0, 5).all { it == 0 } && groups[5] == 0xffff -> isPublic4(inside)
        // Only 2000::/3 is given out. That leaves out loopback, local, link-local and multicast addresses.
        (groups[0] and 0xe000) != 0x2000 -> false
        groups[0] == 0x2001 && groups[1] < 0x200 -> false // protocol assignments, with tunnels to an IPv4 address
        groups[0] == 0x2001 && groups[1] == 0xdb8 -> false // examples
        groups[0] == 0x2002 -> false // a tunnel to an IPv4 address
        groups[0] == 0x3fff && groups[1] < 0x1000 -> false // examples
        else -> true
    }
}
