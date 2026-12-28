package dev.miniapp.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** An app reads below the addresses the person agreed to, and nowhere else. */
@OptIn(ExperimentalCoroutinesApi::class)
class WebGetTest {
    private val addresses = listOf(ADDRESS, "https://data.example.net/")
    private val fixtures = json.parseToJsonElement("""{"fixtures":[]}""")

    private suspend fun TestScope.reading(): Triple<Phone, InstalledApp, Page> {
        val phone = Phone(backgroundScope)
        phone.broker.get = { Reply.Ok(fixtures) }
        val app = phone.install(WEB)
        phone.allow(app, Grant.WEB)
        return Triple(phone, app, phone.open(app))
    }

    private fun url(url: String) = """{"url":${JsonPrimitive(url)}}"""

    @Test
    fun `an address below a declared one is asked for exactly as it was written`() {
        val good = listOf(
            ADDRESS,
            "${ADDRESS}fixtures",
            "${ADDRESS}fixtures/",
            "${ADDRESS}teams/7/fixtures.json",
            "${ADDRESS}fixtures?team=7&from=2026-07-16",
            "${ADDRESS}search?q=made%20up&x=a/b?c",
            "${ADDRESS}?team=7",
            "https://data.example.net/a_b/~c/1.0",
            ADDRESS + "x".repeat(2048),
        )
        for (address in good) assertEquals(address, address, webUrlBelow(address, addresses))
    }

    @Test
    fun `whatever could lead somewhere else is refused`() {
        val bad = mapOf(
            "another path" to "https://api.example.org/v2/fixtures",
            "the address without its slash" to "https://api.example.org/v1",
            "a longer name that starts the same" to "https://api.example.org/v10/fixtures",
            "a way up" to "${ADDRESS}../v2/fixtures",
            "a way up at the end" to "$ADDRESS..",
            "a dot as a part" to "$ADDRESS./fixtures",
            "an escaped way up" to "$ADDRESS%2e%2e/v2/fixtures",
            "an escaped slash" to "${ADDRESS}a%2Fb",
            "an escaped character of any kind in the path" to "${ADDRESS}a%20b",
            "an empty part" to "${ADDRESS}a//b",
            "a backslash" to "$ADDRESS..\\v2",
            "another host that starts the same" to "https://api.example.org.evil.example/v1/fixtures",
            "a user name" to "https://user@api.example.org/v1/fixtures",
            "the address as a user name" to "https://api.example.org/v1/@evil.example/",
            "a port" to "https://api.example.org:8443/v1/fixtures",
            "plain http" to "http://api.example.org/v1/fixtures",
            "capital letters in the scheme" to "HTTPS://api.example.org/v1/fixtures",
            "capital letters in the host" to "https://API.example.org/v1/fixtures",
            "a part after the hash" to "${ADDRESS}fixtures#top",
            "a hash in the query" to "${ADDRESS}fixtures?a=1#top",
            "a broken escape in the query" to "${ADDRESS}fixtures?a=%zz",
            "a space" to "${ADDRESS}fix tures",
            "a space in the query" to "${ADDRESS}fixtures?a=b c",
            "a line break" to "${ADDRESS}fixtures\n",
            "a letter that is not plain" to "${ADDRESS}fixt\u00fcres",
            "more than 2 KB after the address" to ADDRESS + "x".repeat(2049),
            "a long query" to "$ADDRESS?" + "x".repeat(2048),
            "nothing" to "",
        )
        for ((what, address) in bad) assertNull(what, webUrlBelow(address, addresses))
    }

    @Test
    fun `the address is sent as it was checked, with the addresses the person saw`() = runTest {
        val (phone, app, page) = reading()
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertEquals(fixtures, page.answer(ticket).data)
        assertEquals(listOf("${ADDRESS}fixtures?team=7"), phone.broker.urls)
        val line = phone.log(app).single()
        assertEquals(Grant.WEB, line.what)
        // The app chose all of it, so the person can read all of it.
        assertEquals("${ADDRESS}fixtures?team=7", line.sent)
        assertEquals(Outcome.OK, line.outcome)
        assertEquals("INVALID_INPUT", page.refused("web/get", url("https://api.example.org/v2/fixtures")))
        assertEquals("INVALID_INPUT", page.refused("web/get", url(ADDRESS + "x".repeat(2049))))
        assertEquals(1, phone.broker.urls.size)
    }

    @Test
    fun `an answer is never fresh, and an older one only helps when the phone is offline`() = runTest {
        val (phone, _, page) = reading()
        repeat(2) {
            val ticket = page.ticket("web/get", FIXTURES)
            runCurrent()
            assertEquals("false", page.answer(ticket).stale)
        }
        assertEquals(2, phone.broker.urls.size)
        phone.broker.get = { Reply.Offline }
        phone.clock.advance(23 * 3_600_000L)
        val stale = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertEquals("true", page.answer(stale).stale)
        phone.clock.advance(2 * 3_600_000L)
        val gone = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertEquals("OFFLINE", page.answer(gone).reason)
    }

    @Test
    fun `an answer over 100 KB is refused whole`() = runTest {
        val (phone, _, page) = reading()
        phone.broker.get = { Reply.Ok(JsonPrimitive("x".repeat(100 * 1024))) }
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertEquals("SERVICE_FAILED", page.answer(ticket).reason)
        phone.broker.get = { Reply.Ok(JsonPrimitive("x".repeat(99 * 1024))) }
        val fits = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertNotNull(page.answer(fits).data)
    }

    @Test
    fun `sixty requests an hour for each app`() = runTest {
        val (phone, _, page) = reading()
        repeat(60) {
            page.ticket("web/get", url("${ADDRESS}fixtures?page=$it"))
            runCurrent()
        }
        assertEquals(60, page.later().count { it.data != null })
        assertEquals("LIMIT_REACHED", page.refused("web/get", FIXTURES))
        phone.clock.advance(3_600_000L)
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertNotNull(page.answer(ticket).data)
    }

    @Test
    fun `an address that is switched off while a request waits gives nothing`() = runTest {
        val (phone, app, page) = reading()
        val answer = CompletableDeferred<Reply>()
        phone.broker.get = { answer.await() }
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = false)
        answer.complete(Reply.Ok(fixtures))
        runCurrent()
        val late = page.answer(ticket)
        assertEquals("ACCESS_OFF", late.reason)
        assertNull(late.data)
        // Nothing of it was kept: on again and offline, there is no older answer to show.
        phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = true)
        phone.broker.get = { Reply.Offline }
        val again = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertEquals("OFFLINE", page.answer(again).reason)
    }
}
