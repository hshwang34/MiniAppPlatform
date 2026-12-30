package dev.miniapp.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Private data and an address of the app's own come together only after the person said so, in a question of its own.
 * The app is marked once it could read private data, and the mark stays.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PrivateDataTest {
    private val kinds = setOf("health.steps", "health.sleep")

    @Test
    fun `health first, then the address, kept apart, turns the address off`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        assertEquals(kinds, phone.facts(app).privateKinds)
        val page = phone.open(app)
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        val first = phone.asker.question as Question.UseAddress
        assertEquals(listOf(ADDRESS), first.addresses)
        assertEquals("Loads the fixtures.", first.reason)
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        // Its own question, after the first one.
        val second = phone.asker.question as Question.SendPrivate
        assertEquals(kinds, second.kinds)
        assertEquals(listOf(ADDRESS), second.addresses)
        assertTrue(second.readsNow)
        assertTrue(page.later().isEmpty() && phone.broker.urls.isEmpty())
        phone.asker.answer(Answer(allowed = false))
        runCurrent()
        assertEquals("ACCESS_OFF", page.answer(ticket).reason)
        assertEquals(GrantState.OFF, phone.grant(app, Grant.WEB)!!.state)
        assertEquals(Sending.APART, phone.facts(app).sending)
        assertEquals("ACCESS_OFF", page.refused("web/get", FIXTURES))
        assertTrue(phone.broker.urls.isEmpty())
        // What was allowed first goes on.
        val steps = page.ticket(params = STEPS)
        runCurrent()
        assertNotNull(page.answer(steps).data)
        assertEquals(2, phone.asker.asked.size)
    }

    @Test
    fun `the address first, then health, kept apart, leaves health off and the app unmarked`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, Grant.WEB)
        val page = phone.open(app)
        val ticket = page.ticket(params = STEPS)
        runCurrent()
        assertTrue((phone.asker.question as Question.UseBlock).hasOwnAddress)
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertEquals(kinds, (phone.asker.question as Question.SendPrivate).kinds)
        assertTrue(phone.health.requests.isEmpty())
        phone.asker.answer(Answer(allowed = false))
        runCurrent()
        assertEquals("ACCESS_OFF", page.answer(ticket).reason)
        assertEquals(GrantState.OFF, phone.grant(app, "health")!!.state)
        assertTrue(phone.health.requests.isEmpty())
        // It never read anything, so it holds nothing private.
        assertTrue(phone.facts(app).privateKinds.isEmpty())
        assertEquals("ACCESS_OFF", page.refused("blocks/call", STEPS))
        phone.broker.get = { Reply.Ok(json.parseToJsonElement("""{"fixtures":[]}""")) }
        val get = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertNotNull(page.answer(get).data)
    }

    @Test
    fun `allow sending lets both work, whichever came first`() = runTest {
        for (first in listOf("health", Grant.WEB)) {
            val phone = Phone(backgroundScope)
            phone.broker.get = { Reply.Ok(json.parseToJsonElement("""{"fixtures":[]}""")) }
            val app = phone.install(HEALTH, WEB)
            phone.allow(app, first)
            val page = phone.open(app)
            val ticket = if (first == "health") page.ticket("web/get", FIXTURES) else page.ticket(params = STEPS)
            runCurrent()
            phone.asker.answer(Answer(allowed = true))
            runCurrent()
            assertTrue(first, phone.asker.question is Question.SendPrivate)
            phone.asker.answer(Answer(allowed = true))
            runCurrent()
            assertNotNull(first, page.answer(ticket).data)
            assertEquals(Sending.BOTH, phone.facts(app).sending)
            assertEquals(kinds, phone.facts(app).privateKinds)
            val steps = page.ticket(params = STEPS)
            val get = page.ticket("web/get", FIXTURES)
            runCurrent()
            assertEquals(first, setOf(steps, get), page.later().filter { it.data != null }.map { it.ticket }.toSet())
            assertEquals(first, 2, phone.asker.asked.size)
        }
    }

    @Test
    fun `a page that loads again under the second question keeps them apart`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        val page = phone.open(app)
        page.ticket("web/get", FIXTURES)
        runCurrent()
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertTrue(phone.asker.question is Question.SendPrivate)
        page.session.pageLoadEnded(page.load)
        runCurrent()
        assertEquals(Sending.APART, phone.facts(app).sending)
        assertEquals(GrantState.OFF, phone.grant(app, Grant.WEB)!!.state)
    }

    @Test
    fun `leaving the screen under the second question decides nothing, not even the first yes`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        val page = phone.open(app)
        page.ticket("web/get", FIXTURES)
        runCurrent()
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertTrue(phone.asker.question is Question.SendPrivate)
        page.session.close()
        runCurrent()
        assertNull(phone.asker.question)
        assertNull(phone.facts(app).sending)
        assertNull(phone.grant(app, Grant.WEB))
        assertTrue(phone.broker.urls.isEmpty())
    }

    @Test
    fun `the mark stays when the private block is switched off, because the copies stay`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        phone.gateway.setBlockAccess(app.appId, "health", on = false)
        assertEquals(kinds, phone.facts(app).privateKinds)
        val page = phone.open(app)
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        val second = phone.asker.question as Question.SendPrivate
        assertFalse(second.readsNow)
        assertEquals(kinds, second.kinds)
        phone.asker.answer(Answer(allowed = false))
        runCurrent()
        assertEquals("ACCESS_OFF", page.answer(ticket).reason)
    }

    @Test
    fun `the mark stays across an update that drops the private block`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        phone.allow(app, "health")
        val updated = phone.install(RECORDS, WEB, versionCode = 2)
        assertNull(phone.grant(updated, "health"))
        assertEquals(kinds, phone.facts(updated).privateKinds)
        val page = phone.open(updated)
        page.ticket("web/get", FIXTURES)
        runCurrent()
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertTrue(phone.asker.question is Question.SendPrivate)
    }

    @Test
    fun `only removing the app takes the mark away`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        phone.gateway.remove(app.appId)
        val again = phone.install(HEALTH, WEB)
        // An own address brings text from outside, so that mark is there from the start again.
        assertEquals(AppFacts(arrival = Arrival.MADE_HERE, heldOutsideText = true), phone.facts(again))
    }

    @Test
    fun `the person's switches can't bring them together without that answer`() = runTest {
        val phone = Phone(backgroundScope)
        phone.broker.get = { Reply.Ok(json.parseToJsonElement("""{"fixtures":[]}""")) }
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        assertRefusal(RefusalCode.ACCESS_OFF) { phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = true) }
        assertNull(phone.grant(app, Grant.WEB))
        phone.allowSending(app)
        phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = true)
        val page = phone.open(app)
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        assertTrue(phone.asker.asked.isEmpty())
        // Changing the answer later takes the address away again, and the next call finds out.
        phone.gateway.answerAboutSending(app.appId, Sending.APART)
        assertEquals("ACCESS_OFF", page.refused("web/get", FIXTURES))

        val other = phone.install(HEALTH, WEB, id = "dev.miniapp.other", name = "Other")
        phone.allow(other, Grant.WEB)
        assertRefusal(RefusalCode.ACCESS_OFF) { phone.gateway.setBlockAccess(other.appId, "health", on = true) }
        assertNull(phone.grant(other, "health"))
    }

    @Test
    fun `an address that was allowed before the app could read private data stops until the person says so`() =
        runTest {
            val phone = Phone(backgroundScope)
            phone.broker.get = { Reply.Ok(json.parseToJsonElement("""{"fixtures":[]}""")) }
            val app = phone.install(RECORDS, WEB)
            phone.allow(app, Grant.WEB)
            // An assistant copied private data into it.
            phone.store.transaction { it.putFacts(app.appId, it.facts(app.appId).copy(privateKinds = kinds)) }
            assertEquals(AccessState.NOT_ASKED, phone.gateway.appAccess(app.appId).blocks.single().state)
            val page = phone.open(app)
            val ticket = page.ticket("web/get", FIXTURES)
            runCurrent()
            // Only the sending is asked. The address itself was agreed to.
            val question = phone.asker.asked.single() as Question.SendPrivate
            assertEquals(kinds, question.kinds)
            assertFalse(question.readsNow)
            assertTrue(phone.broker.urls.isEmpty() && page.later().isEmpty())
            phone.asker.answer(Answer(allowed = true))
            runCurrent()
            assertNotNull(page.answer(ticket).data)
            assertEquals(kinds, phone.facts(app).sendingKinds)
        }

    @Test
    fun `a page that loads again under that question keeps them apart too`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEB)
        phone.allow(app, Grant.WEB)
        phone.store.transaction { it.putFacts(app.appId, it.facts(app.appId).copy(privateKinds = kinds)) }
        val page = phone.open(app)
        page.ticket("web/get", FIXTURES)
        runCurrent()
        assertTrue(phone.asker.question is Question.SendPrivate)
        page.session.pageLoadEnded(page.load)
        runCurrent()
        assertEquals(Sending.APART, phone.facts(app).sending)
        assertEquals(GrantState.OFF, phone.grant(app, Grant.WEB)!!.state)
        assertTrue(phone.broker.urls.isEmpty())
    }

    // Who chose the address

    @Test
    fun `the question says when someone else chose the address`() = runTest {
        assertFalse(askedAsSomeoneElses(Arrival.MADE_HERE))
        assertTrue(askedAsSomeoneElses(Arrival.FILE))
        assertTrue(askedAsSomeoneElses(Arrival.PLAYGROUND))
        // An update that was made here doesn't make someone else's app the person's own.
        assertTrue(askedAsSomeoneElses(Arrival.FILE, update = Arrival.MADE_HERE))
        assertTrue(askedAsSomeoneElses(Arrival.MADE_HERE, update = Arrival.FILE))
        assertFalse(askedAsSomeoneElses(Arrival.MADE_HERE, update = Arrival.MADE_HERE))
    }

    private suspend fun TestScope.askedAsSomeoneElses(arrival: Arrival, update: Arrival? = null): Boolean {
        val phone = Phone(backgroundScope)
        var app = phone.install(WEB, arrival = arrival)
        if (update != null) app = phone.install(WEB, versionCode = 2, arrival = update)
        phone.open(app).ticket("web/get", FIXTURES)
        runCurrent()
        return (phone.asker.question as Question.UseAddress).chosenBySomeoneElse
    }
}
