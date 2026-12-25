package dev.miniapp.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An operation that keeps sending, as a moving position will. The catalog has none yet, so these use a made-up
 * location block.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveBlocksTest {
    private suspend fun TestScope.following(): Triple<Phone, InstalledApp, Page> {
        val phone = Phone(backgroundScope, catalogWith { it + LOCATION })
        val app = phone.install(FOLLOW)
        phone.gateway.setBlockAccess(app.appId, "location", on = true, choice = "approximate")
        return Triple(phone, app, phone.open(app))
    }

    @Test
    fun `the first position answers the ticket, and the next ones follow by the same name`() = runTest {
        val (phone, app, page) = following()
        val watch = page.ticket(params = WATCH)
        runCurrent()
        assertEquals(1, phone.location.watching)
        assertEquals("approximate", phone.location.requests.single().choice)
        assertTrue(page.later().isEmpty())
        // No position yet is an answer like any other.
        phone.location.events.tryEmit(position(found = false))
        runCurrent()
        val first = page.answer(watch)
        assertEquals("""{"found":false}""", first.data.toString())
        phone.location.events.tryEmit(position())
        phone.location.events.tryEmit(position())
        runCurrent()
        val events = page.later()
        assertEquals(listOf(Calls.EVENT, Calls.EVENT), events.map { it.method })
        assertEquals(listOf<String?>(watch, watch), events.map { it.watch })
        assertTrue(events.all { "ageSeconds" in it.data.toString() })
        // One read, however long it goes on.
        assertEquals(listOf(Outcome.OK), phone.log(app).map { it.outcome })
        assertNull(phone.log(app).single().sent)
    }

    @Test
    fun `stopping ends it, and the phone stops reading`() = runTest {
        val (phone, _, page) = following()
        val watch = page.ticket(params = WATCH)
        runCurrent()
        phone.location.events.tryEmit(position())
        runCurrent()
        page.later()
        assertEquals(watch, page.result("blocks/stop", """{"watch":"$watch"}""").getValue("watch").toString().trim('"'))
        runCurrent()
        assertEquals(0, phone.location.watching)
        phone.location.events.tryEmit(position())
        runCurrent()
        assertTrue(page.later().isEmpty())
    }

    @Test
    fun `two things may be followed at once`() = runTest {
        val (_, _, page) = following()
        page.ticket(params = WATCH)
        page.ticket(params = WATCH)
        assertEquals("LIMIT_REACHED", page.refused("blocks/call", WATCH))
    }

    @Test
    fun `switching the block off ends it at once`() = runTest {
        val (phone, app, page) = following()
        val watch = page.ticket(params = WATCH)
        runCurrent()
        phone.location.events.tryEmit(position())
        runCurrent()
        page.later()
        phone.gateway.setBlockAccess(app.appId, "location", on = false)
        runCurrent()
        val end = page.later().single()
        assertEquals(Calls.EVENT, end.method)
        assertEquals(watch, end.watch)
        assertEquals("ACCESS_OFF", end.reason)
        assertEquals(0, phone.location.watching)
        phone.location.events.tryEmit(position())
        runCurrent()
        assertTrue(page.later().isEmpty())
    }

    @Test
    fun `leaving the screen, loading it again and closing it all end it`() = runTest {
        for (leave in listOf<(Page) -> Unit>({ it.session.hide() }, { it.session.close() })) {
            val (phone, _, page) = following()
            page.ticket(params = WATCH)
            runCurrent()
            leave(page)
            runCurrent()
            assertEquals(0, phone.location.watching)
        }
        val (phone, _, page) = following()
        page.ticket(params = WATCH)
        runCurrent()
        page.reload()
        page.result("access/list")
        runCurrent()
        assertEquals(0, phone.location.watching)
    }

    @Test
    fun `a position that doesn't fit the catalog ends it`() = runTest {
        val (phone, _, page) = following()
        val watch = page.ticket(params = WATCH)
        runCurrent()
        phone.location.events.tryEmit(position())
        runCurrent()
        page.later()
        phone.location.events.tryEmit(Reply.Ok(json.parseToJsonElement("""{"found":true,"street":"Made-up Road 1"}""")))
        runCurrent()
        val end = page.later().single()
        assertEquals("SERVICE_FAILED", end.reason)
        assertEquals(watch, end.watch)
        assertEquals(0, phone.location.watching)
    }

    @Test
    fun `the first answer must come within ten seconds`() = runTest {
        val (phone, _, page) = following()
        val watch = page.ticket(params = WATCH)
        advanceTimeBy(10_001)
        runCurrent()
        assertEquals("SERVICE_FAILED", page.answer(watch).reason)
        assertEquals(0, phone.location.watching)
    }

    @Test
    fun `what the phone block chose for this app is kept, and given back each time`() = runTest {
        val (phone, app, page) = following()
        val first = page.ticket(params = WATCH)
        runCurrent()
        assertNull(phone.location.requests.single().kept)
        phone.location.events.tryEmit(Reply.Ok(position().data, keep = "source-a"))
        runCurrent()
        assertNotNull(page.answer(first).data)
        assertEquals("source-a", phone.grant(app, "location")!!.kept)
        page.result("blocks/stop", """{"watch":"$first"}""")
        runCurrent()
        // It is chosen once. A later answer can't change it.
        page.ticket(params = WATCH)
        runCurrent()
        assertEquals("source-a", phone.location.requests.last().kept)
        phone.location.events.tryEmit(Reply.Ok(position().data, keep = "source-b"))
        runCurrent()
        assertEquals("source-a", phone.grant(app, "location")!!.kept)
        // The person's switch keeps it too.
        phone.gateway.setBlockAccess(app.appId, "location", on = false)
        phone.gateway.setBlockAccess(app.appId, "location", on = true)
        assertEquals("source-a", phone.grant(app, "location")!!.kept)
        assertEquals("approximate", phone.grant(app, "location")!!.choice)
    }
}
