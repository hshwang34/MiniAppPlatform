package dev.miniapp.platform.connections

import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Answer
import dev.miniapp.core.Asker
import dev.miniapp.core.Grant
import dev.miniapp.core.GrantState
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Question
import dev.miniapp.core.RefusalCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Who may be asked what, and when an answer counts. How the sheet is drawn is tested on a phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuestionsTest {
    private fun app(name: String) = InstalledApp(name, "dev.miniapp.$name", name, "1.0", 1, "r1", "s", "{}", 0)
    private fun address(name: String) = Question.UseAddress(app(name), listOf(ADDRESS), "x", chosenBySomeoneElse = false)

    // One at a time

    @Test
    fun `a second question waits until the first is answered`() = runTest {
        val asker = PlatformAsker(Catalog.standard)
        val first = async { asker.ask(address("one")) }
        val second = async { asker.ask(address("two")) }
        runCurrent()
        assertEquals("Let one connect to this address?", asker.open.value!!.words.title)
        asker.open.value!!.answer(Answer(allowed = true))
        assertEquals(Answer(allowed = true), first.await())
        runCurrent()
        // The yes to the first is not a yes to the second.
        assertFalse(second.isCompleted)
        assertEquals("Let two connect to this address?", asker.open.value!!.words.title)
        asker.open.value!!.close()
        assertEquals(Answer.NOT_NOW, second.await())
        assertNull(asker.open.value)
    }

    @Test
    fun `closing a question allows nothing, and only the first answer counts`() = runTest {
        val asker = PlatformAsker(Catalog.standard)
        val asked = async { asker.ask(address("one")) }
        runCurrent()
        val open = asker.open.value!!
        open.close()
        // A tap on Allow that was already under way.
        open.answer(Answer(allowed = true))
        assertEquals(Answer.NOT_NOW, asked.await())
        assertFalse(Answer.NOT_NOW.allowed)
    }

    @Test
    fun `a question goes away when whoever asked stops waiting`() = runTest {
        val asker = PlatformAsker(Catalog.standard)
        val left = async { asker.ask(address("one")) }
        val next = async { asker.ask(address("two")) }
        runCurrent()
        val gone = asker.open.value!!
        left.cancel()
        runCurrent()
        // The next one is shown, and an answer to the one that went away reaches nobody.
        assertEquals("Let two connect to this address?", asker.open.value!!.words.title)
        gone.answer(Answer(allowed = true))
        runCurrent()
        assertFalse(next.isCompleted)
        next.cancel()
        runCurrent()
        assertNull(asker.open.value)
    }

    // Touches

    @Test
    fun `a touch counts only if it began after the question had stood still for a moment`() {
        var now = 1_000L
        val guard = TouchGuard(settleMillis = 500) { now }
        // Not shown yet.
        assertFalse(guard.accepts(now))
        guard.shown(true)
        assertFalse(guard.settled)
        assertFalse("at the moment it appears", guard.accepts(1_000))
        assertFalse("just before it settled", guard.accepts(1_499))
        assertTrue(guard.accepts(1_500))
        now = 1_500
        assertTrue(guard.settled)
    }

    @Test
    fun `a touch from before is refused however late it is handled`() {
        var now = 1_000L
        val guard = TouchGuard(settleMillis = 500) { now }
        guard.shown(true)
        // The phone was busy. Taps aimed at the app below are handed over seconds later.
        now = 9_000
        assertTrue(guard.settled)
        assertFalse(guard.accepts(downAt = 900))
        assertFalse(guard.accepts(downAt = 1_200))
        assertTrue(guard.accepts(downAt = 8_990))
    }

    @Test
    fun `the wait starts again when the question was covered or half shown`() {
        var now = 1_000L
        val guard = TouchGuard(settleMillis = 500) { now }
        guard.shown(true)
        now = 3_000
        // Still in front: that changes nothing.
        guard.shown(true)
        assertTrue(guard.accepts(2_000))
        // Another window came in front, or the sheet was dragged.
        guard.shown(false)
        assertFalse(guard.accepts(3_000))
        assertFalse(guard.settled)
        now = 4_000
        guard.shown(true)
        assertFalse("from while it was away", guard.accepts(3_900))
        assertFalse(guard.accepts(4_499))
        assertTrue(guard.accepts(4_500))
    }

    // The switches of the access screen

    private suspend fun state(phone: TestPhone, app: InstalledApp, block: String) =
        phone.store.read { it.grant(app.appId, block) }?.state

    @Test
    fun `a switch that brings nothing private to an address needs no question`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, WEATHER, HEALTH, WEB)
        val switches = AccessSwitches(phone.gateway, Asker { fail("Nothing to ask"); Answer.NOT_NOW })
        assertTrue(switches.set(app.appId, "weather", on = true))
        assertTrue(switches.set(app.appId, Grant.WEB, on = true))
        assertEquals(GrantState.ALLOWED, state(phone, app, "weather"))
        assertEquals(GrantState.ALLOWED, state(phone, app, Grant.WEB))
        assertTrue(switches.set(app.appId, "weather", on = false))
        assertEquals(GrantState.OFF, state(phone, app, "weather"))
    }

    @Test
    fun `health beside an approved address is asked about first, and keeping apart leaves it off`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        val asked = mutableListOf<Question>()
        var allow = false
        val switches = AccessSwitches(phone.gateway, Asker { asked += it; Answer(allowed = allow) })
        switches.set(app.appId, Grant.WEB, on = true)
        assertTrue(asked.isEmpty())

        assertFalse(switches.set(app.appId, "health", on = true))
        val question = asked.single() as Question.SendPrivate
        assertEquals(setOf("health.steps", "health.sleep"), question.kinds)
        assertEquals(listOf(ADDRESS), question.addresses)
        // The address stays as it was, and health is not on.
        assertEquals(GrantState.ALLOWED, state(phone, app, Grant.WEB))
        assertTrue(state(phone, app, "health") != GrantState.ALLOWED)

        allow = true
        assertTrue(switches.set(app.appId, "health", on = true))
        assertEquals(2, asked.size)
        assertEquals(GrantState.ALLOWED, state(phone, app, "health"))
    }

    @Test
    fun `only the types that are switched on are asked about`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        val asked = mutableListOf<Question>()
        val switches = AccessSwitches(phone.gateway, Asker { asked += it; Answer(allowed = true) })
        switches.set(app.appId, Grant.WEB, on = true)
        assertTrue(switches.set(app.appId, "health", on = true, operations = setOf("steps")))
        assertEquals(setOf("health.steps"), (asked.single() as Question.SendPrivate).kinds)
        assertEquals(setOf("steps"), phone.store.read { it.grant(app.appId, "health") }!!.operations)
    }

    @Test
    fun `a yes to a question that no longer stands turns nothing on, and what stands now is asked`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        val asked = mutableListOf<Question.SendPrivate>()
        val switches = AccessSwitches(phone.gateway, Asker { question ->
            asked += question as Question.SendPrivate
            // While the person reads the first question, the app comes to hold something more.
            if (asked.size == 1) phone.store.transaction { tx ->
                tx.putFacts(app.appId, tx.facts(app.appId).copy(privateKinds = setOf("health.weight")))
            }
            Answer(allowed = true)
        })
        switches.set(app.appId, Grant.WEB, on = true)
        assertTrue(switches.set(app.appId, "health", on = true))
        assertEquals(2, asked.size)
        assertFalse("health.weight" in asked[0].kinds)
        assertTrue("health.weight" in asked[1].kinds)
        assertEquals(GrantState.ALLOWED, state(phone, app, "health"))
    }

    @Test
    fun `an app that keeps changing is not asked about forever`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        var asked = 0
        val kinds = listOf("health.weight", "health.heart_rate", "health.exercise", "location")
        val switches = AccessSwitches(phone.gateway, Asker {
            val more = kinds.take(++asked).toSet()
            phone.store.transaction { tx -> tx.putFacts(app.appId, tx.facts(app.appId).copy(privateKinds = more)) }
            Answer(allowed = true)
        })
        switches.set(app.appId, Grant.WEB, on = true)
        try {
            switches.set(app.appId, "health", on = true)
            fail("It was turned on")
        } catch (e: dev.miniapp.core.Refusal) {
            assertEquals(RefusalCode.ACCESS_OFF, e.code)
        }
        assertEquals(3, asked)
        assertTrue(state(phone, app, "health") != GrantState.ALLOWED)
    }
}
