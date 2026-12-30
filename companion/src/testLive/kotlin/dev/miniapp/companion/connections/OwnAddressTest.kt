package dev.miniapp.companion.connections

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnAddressTest {
    private val approved = listOf("https://data.example.org/v1/")

    @Test
    fun `an address may be approved only in its one plain form`() {
        val good =
            listOf(
                "https://data.example.org/",
                "https://data.example.org/v1/",
                "https://xn--bcher-kva.example/a.b/c_d~e-f/",
            )
        assertEquals(emptyList<String>(), good.filterNot(::isOwnAddress))
        val bad = listOf(
            "http://data.example.org/v1/", "HTTPS://data.example.org/v1/", "https://data.example.org",
            "https://data.example.org/v1",
            "https://user@data.example.org/v1/", "https://user:word@data.example.org/v1/",
            "https://data.example.org:443/v1/",
            "https://data.example.org:/v1/", "https://data.example.org/v1/?a=b", "https://data.example.org/v1/#a",
            "https://Data.example.org/v1/", "https://127.0.0.1/v1/", "https://[::1]/v1/", "https://localhost/v1/",
            "https://2130706433/", "https://0x7f.0.0.1/", "https://data.example.org./v1/",
            "https://data_x.example.org/v1/",
            "https://data.example.org//", "https://data.example.org/v1//", "https://data.example.org/../",
            "https://data.example.org/./",
            "https://data.example.org/v%31/", "https://data.example.org/a%2Fb/", "https://data.example.org/a b/",
            "https://bücher.example/", "https://data.example.org\\@evil.test/", "", "data.example.org/v1/",
            "//data.example.org/v1/",
        )
        assertEquals(emptyList<String>(), bad.filter(::isOwnAddress))
    }

    @Test
    fun `an address below an approved one is read as written`() {
        val below = listOf(
            "https://data.example.org/v1/",
            "https://data.example.org/v1/items",
            "https://data.example.org/v1/items/42/",
            "https://data.example.org/v1/items?page=2&sort=name",
            "https://data.example.org/v1/search?q=two%20words&from=2026-01-01T00:00:00Z",
            "https://data.example.org/v1/?next=https://other.test/a/../b",
        )
        for (url in below) assertEquals(url, addressToRead(url, approved)?.toString())
        assertEquals("data.example.org", addressToRead(below[1], approved)!!.host)
    }

    @Test
    fun `any of the approved addresses will do`() {
        val several =
            listOf("https://one.example.org/", "https://two.example.org/feed/", "https://data.example.org/v1/")
        assertEquals(
            "https://two.example.org/feed/today",
            addressToRead("https://two.example.org/feed/today", several)?.toString(),
        )
        assertNull(addressToRead("https://two.example.org/other", several))
    }

    @Test
    fun `nothing leads out of what was approved`() {
        val outside = listOf(
            // Above or beside it.
            "https://data.example.org/", "https://data.example.org/v1", "https://data.example.org/v2/items",
            "https://data.example.org/v10/",
            // Dots, also escaped ones, and escaped slashes.
            "https://data.example.org/v1/../v2/items", "https://data.example.org/v1/..",
            "https://data.example.org/v1/./items",
            "https://data.example.org/v1/%2e%2e/v2/", "https://data.example.org/v1/%2E%2E%2Fv2",
            "https://data.example.org/v1/a%2Fb",
            "https://data.example.org/v1/a%5Cb", "https://data.example.org/v1//items",
            "https://data.example.org/v1/a\\..\\b",
            // A user name, a port, a part after #.
            "https://user@data.example.org/v1/items", "https://data.example.org@other.test/v1/items",
            "https://user:word@data.example.org/v1/items", "https://data.example.org:443/v1/items",
            "https://data.example.org:8443/v1/items", "https://data.example.org:/v1/items",
            "https://data.example.org/v1/items#part",
            // Another host, or the same one written another way.
            "https://other.test/v1/items", "https://data.example.org.other.test/v1/items",
            "https://xdata.example.org/v1/items",
            "https://DATA.example.org/v1/items", "https://data.example.org./v1/items", "https://127.0.0.1/v1/items",
            "https://[::1]/v1/items", "https://192.168.1.1/v1/items",
            // Not HTTPS, or not an address.
            "http://data.example.org/v1/items", "HTTPS://data.example.org/v1/items", "ftp://data.example.org/v1/items",
            "//data.example.org/v1/items", "/v1/items", "", " https://data.example.org/v1/items",
            // Characters that the web client would write differently.
            "https://data.example.org/v1/items?q=two words", "https://data.example.org/v1/items?q='a'",
            "https://data.example.org/v1/items?q=%zz",
            "https://data.example.org/v1/items?q=ü", "https://data.example.org/v1/ü",
            "https://data.example.org/v1/items\n",
        )
        assertEquals(emptyList<String>(), outside.filter { addressToRead(it, approved) != null })
    }

    @Test
    fun `an approved address that is not plain approves nothing`() {
        val url = "https://data.example.org/v1/items"
        val notPlain = listOf(
            "https://data.example.org/v1",
            "https://data.example.org/v1/?key=1",
            "http://data.example.org/v1/",
            "https://data.example.org:443/v1/",
            "https://user@data.example.org/v1/",
            "https://data.example.org/v1/../",
        )
        for (address in notPlain) assertNull(address, addressToRead(url, listOf(address)))
        // One that is not plain spoils the rest: the platform would never have sent it.
        assertNull(addressToRead(url, approved + "https://192.168.1.1/"))
        assertNull(addressToRead(url, emptyList()))
        assertNull(addressToRead(url, approved + List(3) { "https://more$it.example.org/" }))
    }

    @Test
    fun `a text that is far too long is refused before it is read closely`() {
        assertFalse(isOwnAddress("https://data.example.org/" + "a/".repeat(1_100)))
        assertTrue(isOwnAddress("https://data.example.org/" + "a/".repeat(1_000)))
        val long = "https://data.example.org/v1/" + "a".repeat(60_000)
        assertNull(addressToRead(long, approved))
        assertNull(
            addressToRead(
                "https://data.example.org/v1/items",
                approved + ("https://data.example.org/" + "a/".repeat(30_000)),
            ),
        )
    }

    @Test
    fun `what an app adds below its address has a longest length`() {
        val longest = "https://data.example.org/v1/items?q=" + "x".repeat(2048 - "items?q=".length)
        assertTrue(addressToRead(longest, approved) != null)
        assertFalse(addressToRead(longest + "x", approved) != null)
    }

    @Test
    fun `a long address needs no more room on the stack than a short one`() {
        val below = "https://data.example.org/v1/"
        val read = mutableListOf<Boolean>()
        val thread = Thread(null, {
            for (query in listOf("x".repeat(2000), "%41".repeat(600))) read += addressToRead(
                "${below}items?q=$query",
                approved,
            ) != null
        }, "small stack", 192 * 1024)
        thread.start()
        thread.join()
        assertEquals(listOf(true, true), read)
    }
}
