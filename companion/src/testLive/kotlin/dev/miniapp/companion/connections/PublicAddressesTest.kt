package dev.miniapp.companion.connections

import java.net.InetAddress
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Which addresses count as private. This app may reach the home network, so nothing it is asked for may lead there. */
class PublicAddressesTest {
    private val notPublic = listOf(
        // This phone.
        "127.0.0.1", "127.255.255.254", "0.0.0.0", "0.1.2.3", "::1", "::",
        // The home or office network.
        "10.0.0.1", "10.255.255.255", "172.16.5.5", "172.31.255.255", "192.168.1.1", "192.168.255.255",
        "fc00::1", "fd12:3456::1", "fec0::1",
        // The link itself, where cloud computers keep their secrets.
        "169.254.169.254", "fe80::1",
        // The carrier's own network.
        "100.64.0.1", "100.127.255.255",
        // To many at once.
        "224.0.0.1", "239.255.255.250", "255.255.255.255", "ff02::1",
        // Set aside: protocols, benchmarks, examples, never given out.
        "192.0.0.1", "192.0.2.1", "192.88.99.1", "198.18.0.1", "198.19.255.255", "198.51.100.1", "203.0.113.1",
        "240.0.0.1", "100::1", "2001:db8::1", "3fff::1", "4000::1", "8000::1",
        // An IPv4 address inside an IPv6 one.
        "::ffff:10.0.0.1", "::ffff:127.0.0.1", "::ffff:192.168.1.1", "::7f00:1", "::10.0.0.1",
        "64:ff9b::a00:1", "64:ff9b::7f00:1", "64:ff9b::c0a8:101", "64:ff9b:1::a00:1",
        "2002:c0a8:101::1", "2002:7f00:1::1", "2002:808:808::1", "2001::1", "2001:0:a00:1::1",
    )

    private val public = listOf(
        "8.8.8.8", "1.1.1.1", "45.0.0.10", "9.255.255.255", "11.0.0.1", "100.63.255.255", "100.128.0.1",
        "169.253.1.1", "172.15.255.255", "172.32.0.1", "192.167.1.1", "192.169.1.1", "198.17.0.1", "198.20.0.1",
        "223.255.255.254", "::ffff:8.8.8.8",
        "2606:4700::1111", "2a00:1450:4001::64", "2001:4860:4860::8888", "64:ff9b::808:808",
    )

    @Test
    fun `addresses that lead into the phone or its network are not public`() {
        assertEquals(emptyList<String>(), notPublic.filter { isPublic(InetAddress.getByName(it)) })
    }

    @Test
    fun `addresses of the internet are public`() {
        assertEquals(emptyList<String>(), public.filterNot { isPublic(InetAddress.getByName(it)) })
    }

    @Test
    fun `a name is refused when any of its addresses is not public`() {
        val found = mapOf(
            "public" to listOf("8.8.8.8", "2606:4700::1111"),
            "private" to listOf("192.168.1.1"),
            "both" to listOf("8.8.8.8", "10.0.0.1"),
            "both the other way" to listOf("fd12:3456::1", "8.8.8.8"),
            "nothing" to emptyList(),
        )
        val resolver = PublicOnly(Dns { name -> found.getValue(name).map(InetAddress::getByName) })
        assertEquals(listOf("8.8.8.8", "2606:4700:0:0:0:0:0:1111"), resolver.lookup("public").map { it.hostAddress })
        for (name in found.keys - "public") assertThrows(name, NotPublic::class.java) { resolver.lookup(name) }
    }
}
