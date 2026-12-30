package dev.miniapp.core

import dev.miniapp.core.testing.FakePageLoad
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A late answer belongs to the load of the page that asked, and goes to that load or nowhere. */
@OptIn(ExperimentalCoroutinesApi::class)
class TicketsTest {
    /** A phone whose service answers only when the test says so. */
    private class Slow(val phone: Phone, val app: InstalledApp, val page: Page) {
        val answers = mutableListOf<CompletableDeferred<Reply>>()

        init {
            phone.broker.call = { _, _, _ -> CompletableDeferred<Reply>().also { answers += it }.await() }
        }

        fun answerAll() = answers.forEach { it.complete(phone.standIn("weather", "forecast")) }

        /** Other values each time, so that nothing comes from the cache. */
        fun forecast(n: Int) = FORECAST.replace("52.52", "$n.5")
    }

    private suspend fun slow(phone: Phone): Slow {
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        return Slow(phone, app, phone.open(app))
    }

    @Test
    fun `a call is answered at once with a ticket that the platform made`() = runTest {
        val slow = slow(Phone(backgroundScope))
        val first = slow.page.ticket(params = slow.forecast(1))
        val second = slow.page.ticket(params = slow.forecast(2))
        assertNotEquals(first, second)
        assertTrue(first.length >= 32)
        runCurrent()
        assertTrue(slow.page.later().isEmpty())
        slow.answers[1].complete(slow.phone.standIn("weather", "forecast"))
        runCurrent()
        assertNotNull(slow.page.answer(second).data)
        // An answer comes once.
        slow.answers[0].complete(slow.phone.standIn("weather", "forecast"))
        runCurrent()
        assertNotNull(slow.page.answer(first).data)
        assertTrue(slow.page.later().isEmpty())
    }

    @Test
    fun `a page that was loaded again never gets the answer the load before it asked for`() = runTest {
        val slow = slow(Phone(backgroundScope))
        val before = slow.page.load
        // Request 0 of the first load.
        slow.page.ticket(params = slow.forecast(1))
        runCurrent()
        slow.page.reload()
        val after = slow.page.load
        // Request 0 again, as every load counts from the start. With request numbers alone the two could be mixed up.
        slow.page.result("access/list")
        slow.answerAll()
        runCurrent()
        assertTrue(before.posted.isEmpty())
        assertTrue(after.posted.isEmpty())
        // What the new load asks for itself reaches it, and only it.
        val own = slow.page.ticket(params = slow.forecast(2))
        runCurrent()
        slow.answerAll()
        runCurrent()
        assertEquals(own, slow.page.answer(own).ticket)
        assertTrue(before.posted.isEmpty())
    }

    @Test
    fun `an answer goes through the load that asked, not through whichever is newest`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val bridge = ScreenBridge(phone.gateway.openScreen(app.appId))
        val load = FakePageLoad()
        val other = FakePageLoad()
        val call = """{"jsonrpc":"2.0","id":0,"method":"blocks/call","params":$FORECAST}"""
        val ticket = json.parseToJsonElement(bridge.onMessage(call, load)!!).jsonObject["result"]!!.jsonObject["ticket"]
        runCurrent()
        assertEquals(1, load.posted.size)
        assertTrue(ticket.toString() in load.posted.single())
        assertTrue(other.posted.isEmpty())
        // A message from another load makes that one the page. What the first one still waits for is dropped.
        val slow = CompletableDeferred<Reply>()
        phone.broker.call = { _, _, _ -> slow.await() }
        bridge.onMessage(call.replace("52.52", "1.5"), load)
        runCurrent()
        bridge.onMessage("""{"jsonrpc":"2.0","id":0,"method":"access/list"}""", other)
        slow.complete(phone.standIn("weather", "forecast"))
        runCurrent()
        assertEquals(1, load.posted.size)
        assertTrue(other.posted.isEmpty())
    }

    @Test
    fun `a call without a page load is the platform's mistake, and gets no ticket`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val bridge = ScreenBridge(phone.gateway.openScreen(app.appId))
        val answer = bridge.onMessage("""{"jsonrpc":"2.0","id":0,"method":"blocks/call","params":$FORECAST}""")!!
        assertTrue(answer, "\"code\":-32603" in answer)
        runCurrent()
        assertTrue(phone.broker.calls.isEmpty())
    }

    @Test
    fun `four calls may wait, and the fifth is refused`() = runTest {
        val slow = slow(Phone(backgroundScope))
        val tickets = (1..4).map { slow.page.ticket(params = slow.forecast(it)) }
        assertEquals("LIMIT_REACHED", slow.page.refused("blocks/call", slow.forecast(5)))
        runCurrent()
        assertEquals(4, slow.answers.size)
        slow.answers[0].complete(slow.phone.standIn("weather", "forecast"))
        runCurrent()
        assertEquals(tickets[0], slow.page.later().single().ticket)
        // One is answered, so one more may wait.
        slow.page.ticket(params = slow.forecast(6))
        assertEquals("LIMIT_REACHED", slow.page.refused("blocks/call", slow.forecast(7)))
    }

    @Test
    fun `loading the page again gives all four places back`() = runTest {
        val slow = slow(Phone(backgroundScope))
        repeat(4) { slow.page.ticket(params = slow.forecast(it)) }
        runCurrent()
        slow.page.reload()
        repeat(4) { slow.page.ticket(params = slow.forecast(10 + it)) }
        assertEquals("LIMIT_REACHED", slow.page.refused("blocks/call", slow.forecast(20)))
    }

    @Test
    fun `closing the screen ends what waits`() = runTest {
        val slow = slow(Phone(backgroundScope))
        slow.page.ticket(params = slow.forecast(1))
        runCurrent()
        slow.page.session.close()
        slow.answerAll()
        runCurrent()
        assertTrue(slow.page.later().isEmpty())
        assertEquals("SESSION_CLOSED", slow.page.refused("blocks/call", slow.forecast(2)))
        // Nothing was kept from the answer that nobody got.
        assertEquals(listOf(Outcome.SENT), slow.phone.log(slow.app).map { it.outcome })
    }

    @Test
    fun `removing the app ends what waits`() = runTest {
        val slow = slow(Phone(backgroundScope))
        slow.page.ticket(params = slow.forecast(1))
        runCurrent()
        slow.phone.gateway.remove(slow.app.appId)
        slow.answerAll()
        runCurrent()
        assertTrue(slow.page.later().isEmpty())
        assertTrue(slow.phone.log(slow.app).isEmpty())
        assertNull(slow.phone.grant(slow.app, "weather"))
        assertEquals("APP_NOT_FOUND", slow.page.refused("blocks/call", slow.forecast(2)))
    }

    // Loads that are over

    private fun call(n: Int) =
        """{"jsonrpc":"2.0","id":0,"method":"blocks/call","params":${FORECAST.replace("52.52", "$n.5")}}"""

    private fun reason(answer: String?) = json.parseToJsonElement(answer!!).jsonObject["error"]?.reason()

    @Test
    fun `a late message of the load before never takes the page back`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val bridge = ScreenBridge(phone.gateway.openScreen(app.appId))
        val before = FakePageLoad()
        val after = FakePageLoad()
        val answer = CompletableDeferred<Reply>()
        phone.broker.call = { _, _, _ -> answer.await() }
        assertNull(reason(bridge.onMessage(call(1), before)))
        runCurrent()
        assertNull(reason(bridge.onMessage(call(2), after)))
        runCurrent()
        // It was sent before the page was loaded again, and arrives only now.
        assertEquals("SESSION_CLOSED", reason(bridge.onMessage(call(3), before)))
        runCurrent()
        // The newer load is still the page: its call still waits, and is answered.
        answer.complete(phone.standIn("weather", "forecast"))
        runCurrent()
        assertEquals(1, after.posted.size)
        assertTrue(before.posted.isEmpty())
        assertEquals(2, phone.broker.calls.size)
        // And it stays so.
        assertEquals("SESSION_CLOSED", reason(bridge.onMessage(call(4), before)))
        assertNull(reason(bridge.onMessage(call(5), after)))
    }

    @Test
    fun `messages of two loads in any order leave only the newer one as the page`() = runTest {
        val orders = listOf("oonn", "onon", "onno", "noon", "nono", "nnoo")
        for (order in orders) {
            val phone = Phone(backgroundScope)
            val app = phone.install(WEATHER)
            phone.allow(app, "weather")
            val session = phone.gateway.openScreen(app.appId)
            val bridge = ScreenBridge(session)
            val old = FakePageLoad()
            val new = FakePageLoad()
            // The host knows which load is over, whatever order the messages come in.
            session.pageLoadEnded(old)
            val reasons = mutableListOf<Pair<Char, String?>>()
            // Each message is handled by itself, beside the others.
            order.forEachIndexed { n, who ->
                launch { reasons += who to reason(bridge.onMessage(call(n), if (who == 'o') old else new)) }
            }
            runCurrent()
            assertEquals(
                order,
                listOf('o' to "SESSION_CLOSED", 'o' to "SESSION_CLOSED"),
                reasons.filter { it.first == 'o' },
            )
            assertEquals(
                order,
                listOf<Pair<Char, String?>>('n' to null, 'n' to null),
                reasons.filter { it.first == 'n' },
            )
            assertEquals(order, 2, new.posted.size)
            assertTrue(order, old.posted.isEmpty())
            assertEquals(order, 2, phone.broker.calls.size)
        }
    }

    @Test
    fun `without a word from the host, a load that was replaced still never comes back`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val bridge = ScreenBridge(phone.gateway.openScreen(app.appId))
        val old = FakePageLoad()
        val new = FakePageLoad()
        val reasons = mutableListOf<String?>()
        listOf(old, new, old, new).forEachIndexed { n, load ->
            launch { reasons += reason(bridge.onMessage(call(n), load)) }
        }
        runCurrent()
        assertEquals(listOf(null, null, "SESSION_CLOSED", null), reasons)
        // What the first load asked for before it was replaced is dropped, as ever.
        assertTrue(old.posted.isEmpty())
        assertEquals(2, new.posted.size)
    }

    @Test
    fun `the host says when a load is over, and what it waited for ends then`() = runTest {
        val slow = slow(Phone(backgroundScope))
        val load = slow.page.load
        repeat(4) { slow.page.ticket(params = slow.forecast(it)) }
        runCurrent()
        slow.page.session.pageLoadEnded(load)
        slow.answerAll()
        runCurrent()
        assertTrue(load.posted.isEmpty())
        assertEquals("SESSION_CLOSED", slow.page.refused("blocks/call", slow.forecast(9)))
        // Saying it again, or for a load that never sent anything, does no harm.
        slow.page.session.pageLoadEnded(load)
        slow.page.session.pageLoadEnded(FakePageLoad())
        slow.page.reload()
        repeat(4) { slow.page.ticket(params = slow.forecast(10 + it)) }
    }
}
