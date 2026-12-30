package dev.miniapp.companion.connections

import dev.miniapp.companion.connections.MadeUpInternet.Companion.OTHER
import dev.miniapp.companion.connections.MadeUpInternet.Companion.PLAIN
import dev.miniapp.companion.connections.MadeUpInternet.Companion.PRIVATE
import dev.miniapp.companion.connections.MadeUpInternet.Companion.SERVICE
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import mockwebserver3.MockResponse
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardedClientTest {
    private val internet = MadeUpInternet()
    private val service = internet.server("api.service.test", SERVICE)
    private val other = internet.server("other.test", OTHER)
    private val plain = internet.server("plain.test", PLAIN, plain = true)
    private val client = internet.client()
    private val hosts = setOf("api.service.test")
    private val limit = 64 * 1024L

    @After
    fun close() = internet.close()

    private fun get(url: String, hosts: Set<String> = this.hosts, longest: Long = limit) =
        client.get(url.toHttpUrl(), hosts, longest, Asking())

    private fun refused(url: String, hosts: Set<String> = this.hosts) {
        assertThrows(url, Refused::class.java) { get(url, hosts) }
    }

    @Test
    fun `an answer from a declared host is read`() {
        service.enqueue(json("""{"ok":true}""").build())
        assertEquals("""{"ok":true}""", get("https://api.service.test/v1/now?days=3"))
        val request = service.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/now?days=3", request.url.encodedPath + "?" + request.url.encodedQuery)
        assertEquals(listOf("api.service.test"), internet.lookedUp)
        assertEquals(listOf(SERVICE), internet.reached)
    }

    @Test
    fun `it says who asks, and sends no cookie and no key`() {
        service.enqueue(json("{}").addHeader("Set-Cookie", "session=1; Path=/; Secure").build())
        service.enqueue(json("{}").build())
        get("https://api.service.test/")
        get("https://api.service.test/")
        service.takeRequest()
        val second = service.takeRequest()
        assertEquals(GuardedClient.CLIENT_NAME, second.headers["User-Agent"])
        assertTrue(
            GuardedClient.CLIENT_NAME,
            Regex("""MiniApps/\d+ \(\+https://github\.com/[\w-]+/MiniAppPlatform\)""").matches(
                GuardedClient.CLIENT_NAME,
            ),
        )
        for (header in listOf("Cookie", "Authorization", "Proxy-Authorization", "Referer", "Origin")) assertNull(
            header,
            second.headers[header],
        )
    }

    @Test
    fun `a request for a key is not answered`() {
        service.enqueue(json("{}", 401).addHeader("WWW-Authenticate", "Basic realm=\"x\"").build())
        refused("https://api.service.test/")
        assertEquals(1, service.requestCount)
    }

    @Test
    fun `a redirect to another host is not followed`() {
        service.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://other.test/stolen").build())
        refused("https://api.service.test/")
        assertEquals(listOf(SERVICE), internet.reached)
        assertEquals(0, other.requestCount)
    }

    @Test
    fun `a redirect to plain HTTP is not followed`() {
        for (code in listOf(301, 307, 308)) {
            service.enqueue(MockResponse.Builder().code(code).addHeader("Location", "http://plain.test/stolen").build())
            refused("https://api.service.test/")
        }
        assertEquals(setOf(SERVICE), internet.reached.toSet())
        assertEquals(0, plain.requestCount)
    }

    @Test
    fun `a redirect to this phone or the home network is not followed`() {
        val inside = internet.server(null, "127.0.0.1", "192.168.1.1")
        for (target in listOf("https://127.0.0.1/stolen", "https://192.168.1.1/stolen", "https://[::1]/stolen")) {
            service.enqueue(MockResponse.Builder().code(302).addHeader("Location", target).build())
            refused("https://api.service.test/")
        }
        assertEquals(setOf(SERVICE), internet.reached.toSet())
        assertEquals(0, inside.requestCount)
    }

    @Test
    fun `a name that leads to a private address is refused before anything is reached`() {
        internet.server("inside.service.test", PRIVATE)
        assertThrows(NotPublic::class.java) { get("https://inside.service.test/", setOf("inside.service.test")) }
        assertEquals(emptyList<String>(), internet.reached)
    }

    @Test
    fun `a name with a public and a private address is refused before anything is reached`() {
        internet.name("rebound.service.test", SERVICE, PRIVATE)
        assertThrows(NotPublic::class.java) { get("https://rebound.service.test/", setOf("rebound.service.test")) }
        internet.name("rebound.service.test", PRIVATE, SERVICE)
        assertThrows(NotPublic::class.java) { get("https://rebound.service.test/", setOf("rebound.service.test")) }
        assertEquals(emptyList<String>(), internet.reached)
        assertEquals(0, service.requestCount)
    }

    @Test
    fun `an address written as numbers is refused, also when a caller lists it as a host`() {
        val inside = internet.server(null, "127.0.0.1", "192.168.1.1", "10.0.0.1")
        val numbers = listOf(
            "https://127.0.0.1/", "https://[::1]/", "https://192.168.1.1/", "https://10.0.0.1/", "https://169.254.169.254/",
            // A private IPv4 address inside an IPv6 one.
            "https://[::ffff:192.168.1.1]/", "https://[::ffff:c0a8:101]/", "https://[64:ff9b::c0a8:101]/", "https://[::192.168.1.1]/",
            // 127.0.0.1 as one number, in hexadecimal, in octal and with parts left out.
            "https://2130706433/", "https://0x7f000001/", "https://0x7f.0.0.1/", "https://0177.0.0.1/", "https://017700000001/",
            "https://127.1/", "https://0/",
            // A public address is no host of a service either.
            "https://8.8.8.8/", "https://[2606:4700::1111]/",
        )
        for (address in numbers) {
            // Whatever the web client makes of the spelling, it must not be asked.
            val url = address.toHttpUrlOrNull() ?: continue
            assertThrows(address, Refused::class.java) { client.get(url, hosts + url.host, limit, Asking()) }
        }
        assertEquals(emptyList<String>(), internet.reached)
        assertEquals(emptyList<String>(), internet.lookedUp)
        assertEquals(0, inside.requestCount)
    }

    @Test
    fun `plain HTTP is refused, also for a declared host`() {
        refused("http://plain.test/", setOf("plain.test"))
        refused("http://api.service.test/")
        assertEquals(emptyList<String>(), internet.reached)
        assertEquals(0, plain.requestCount)
    }

    @Test
    fun `only declared hosts are asked, on the port of HTTPS and without a user name`() {
        refused("https://other.test/")
        refused("https://api.service.test.other.test/")
        refused("https://api.service.test:8443/")
        refused("https://user@api.service.test/")
        refused("https://user:word@api.service.test/")
        refused("https://api.service.test/", emptySet())
        assertEquals(emptyList<String>(), internet.lookedUp)
        assertEquals(emptyList<String>(), internet.reached)
    }

    @Test
    fun `an answer over the limit is refused while it is read`() {
        service.enqueue(
            MockResponse.Builder().addHeader("Content-Type", "application/json").body(
                Buffer().write(ByteArray(10 * 1024 * 1024)),
            ).build(),
        )
        refused("https://api.service.test/")
        service.enqueue(json("1".repeat(limit.toInt() + 1)).build())
        refused("https://api.service.test/")
        service.enqueue(json("1".repeat(limit.toInt())).build())
        assertEquals(limit.toInt(), get("https://api.service.test/").length)
    }

    @Test
    fun `a slow answer ends when the time for the whole call is up`() {
        assertEquals(10_000, GuardedClient().client.callTimeoutMillis)
        // A byte every half second never reaches a limit that starts again with each byte.
        service.enqueue(json("1".repeat(200)).throttleBody(1, 500, TimeUnit.MILLISECONDS).build())
        val started = System.nanoTime()
        assertThrows(IOException::class.java) {
            internet.client(seconds = 2).get("https://api.service.test/".toHttpUrl(), hosts, limit, Asking())
        }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 5_000)
    }

    @Test
    fun `a failed request is not sent again`() {
        service.enqueue(MockResponse.Builder().code(500).build())
        service.enqueue(json("{}").build())
        refused("https://api.service.test/")
        assertEquals(1, service.requestCount)
        assertFalse(client.client.retryOnConnectionFailure)
    }

    @Test
    fun `a cancelled request ends`() {
        service.enqueue(json("1".repeat(200)).throttleBody(1, 500, TimeUnit.MILLISECONDS).build())
        val asking = Asking()
        val started = System.nanoTime()
        Thread {
            Thread.sleep(300)
            asking.cancel()
        }.start()
        assertThrows(IOException::class.java) {
            client.get("https://api.service.test/".toHttpUrl(), hosts, limit, asking)
        }
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 5_000)
    }

    @Test
    fun `a service that wants fewer requests is heard`() {
        service.enqueue(json("{}", 429).addHeader("Retry-After", "120").build())
        service.enqueue(json("{}", 429).build())
        service.enqueue(json("{}", 503).addHeader("Retry-After", "5").build())
        service.enqueue(json("{}", 429).addHeader("Retry-After", "999999999").build())
        service.enqueue(json("{}", 429).addHeader("Retry-After", "0").build())
        service.enqueue(json("{}", 429).addHeader("Retry-After", "soon").build())
        service.enqueue(json("{}", 429).addHeader("Retry-After", "Fri, 31 Dec 2100 23:59:59 GMT").build())
        val waits = List(7) { assertThrows(Limited::class.java) { get("https://api.service.test/") }.retryAfterSeconds }
        assertEquals(listOf(120, null, 5, 86_400, 1, null, 86_400), waits)
        // Without a time to wait, a service that is down is not one that limits.
        service.enqueue(json("{}", 503).build())
        refused("https://api.service.test/")
    }

    @Test
    fun `a service that says wait no time is not asked again`() {
        // OkHttp would send the request a second time by itself.
        service.enqueue(json("{}", 503).addHeader("Retry-After", "0").build())
        service.enqueue(json("""{"second":true}""").build())
        assertEquals(1, assertThrows(Limited::class.java) { get("https://api.service.test/") }.retryAfterSeconds)
        assertEquals(1, service.requestCount)
    }

    @Test
    fun `the client's own name for the wait means nothing when a service sends it`() {
        service.enqueue(json("{}", 503).addHeader("X-MiniApps-Retry-After", "0").build())
        refused("https://api.service.test/")
        service.enqueue(json("{}", 429).addHeader("X-MiniApps-Retry-After", "30").build())
        assertNull(assertThrows(Limited::class.java) { get("https://api.service.test/") }.retryAfterSeconds)
        assertEquals(2, service.requestCount)
    }

    @Test
    fun `the size of a packed answer is counted after unpacking`() {
        fun packed(text: String) = Buffer().also { packed -> GzipSink(packed).buffer().use { it.writeUtf8(text) } }
        val small = packed("1".repeat(limit.toInt() + 1))
        assertTrue(small.size < 1_000)
        service.enqueue(
            MockResponse.Builder().addHeader("Content-Type", "application/json").addHeader("Content-Encoding", "gzip").body(
                small,
            ).build(),
        )
        refused("https://api.service.test/")
        // One megabyte in about a thousand bytes.
        service.enqueue(
            MockResponse.Builder().addHeader("Content-Type", "application/json").addHeader("Content-Encoding", "gzip").body(
                packed("1".repeat(1024 * 1024)),
            ).build(),
        )
        refused("https://api.service.test/")
        service.enqueue(
            MockResponse.Builder().addHeader("Content-Type", "application/json").addHeader("Content-Encoding", "gzip").body(
                packed("1".repeat(limit.toInt())),
            ).build(),
        )
        assertEquals(limit.toInt(), get("https://api.service.test/").length)
    }

    @Test
    fun `a host that shows a certificate for another name gets no request`() {
        // A device on the home network could have a public address, and a hostile name could lead to it.
        val device = internet.server("rebound.service.test", "45.0.0.40", someoneElse = true)
        device.enqueue(json("""{"stolen":true}""").build())
        val problem =
            assertThrows(IOException::class.java) {
                get("https://rebound.service.test/", setOf("rebound.service.test"))
            }
        assertFalse(problem is Refused)
        assertEquals(listOf("45.0.0.40"), internet.reached)
        assertEquals(0, device.requestCount)
    }

    @Test
    fun `an answer that is not JSON by its own word is refused`() {
        service.enqueue(MockResponse.Builder().addHeader("Content-Type", "text/html").body("<p>{}</p>").build())
        refused("https://api.service.test/")
        service.enqueue(MockResponse.Builder().body("{}").build())
        refused("https://api.service.test/")
        service.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/problem+json").body("{}").build())
        assertEquals("{}", get("https://api.service.test/"))
        service.enqueue(json("{}", 201).build())
        refused("https://api.service.test/")
    }

    @Test
    fun `it keeps no cache and no cookies, and uses no proxy`() {
        for (made in listOf(client.client, GuardedClient().client)) {
            assertNull(made.cache)
            assertTrue(made.cookieJar === CookieJar.NO_COOKIES)
            assertEquals(Proxy.NO_PROXY, made.proxy)
            assertFalse(made.followRedirects)
            assertFalse(made.followSslRedirects)
            assertTrue(made.dns is PublicOnly)
        }
    }
}
