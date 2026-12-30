package dev.miniapp.platform.connections

import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Answer
import dev.miniapp.core.Arrival
import dev.miniapp.core.Asker
import dev.miniapp.core.Grant
import dev.miniapp.core.GrantState
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Question
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.ScreenBridge
import dev.miniapp.core.testing.FakePageLoad
import dev.miniapp.platform.install.arrivalFromStudio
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
    private fun address(name: String) =
        Question.UseAddress(app(name), listOf(ADDRESS), "x", chosenBySomeoneElse = false)

    // One at a time

    @Test
    fun `a second question waits until the first is answered`() = runTest {
        val asker = PlatformAsker(everything)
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
        val asker = PlatformAsker(everything)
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
        val asker = PlatformAsker(everything)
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
    fun `a remix from Studio is asked about in the words for someone else's app, also in its later versions`() =
        runTest {
            suspend fun TestPhone.lastLine(appId: String) =
                words(gateway.switchQuestion(appId, Grant.WEB)!!, everything).lines.last()

            val phone = TestPhone(backgroundScope)
            val remix = phone.gateway.install(phone.pack(RECORDS, WEB), arrivalFromStudio(remix = true))
            assertEquals("Someone else chose this address.", phone.lastLine(remix.appId))
            // The next version comes from Studio without the mark.
            val next = phone.gateway.install(phone.pack(RECORDS, WEB, version = 2), arrivalFromStudio(remix = false))
            assertEquals("Someone else chose this address.", phone.lastLine(next.appId))

            // What the person described themselves has no such line.
            val own =
                phone.gateway.install(
                    phone.pack(RECORDS, WEB, name = "Own list", id = "dev.miniapp.own"),
                    arrivalFromStudio(remix = false),
                )
            assertTrue(phone.lastLine(own.appId) != "Someone else chose this address.")
        }

    @Test
    fun `turning a switch on shows the question that the app would bring up, and only a yes turns it on`() = runTest {
        val phone = TestPhone(backgroundScope)
        // Not made here, so the address was chosen by someone else.
        val app = phone.gateway.install(phone.pack(RECORDS, WEATHER, HEALTH, WEB), Arrival.FILE)
        val asked = mutableListOf<Question>()
        var allow = false
        val switches = AccessSwitches(
            phone.gateway,
            Asker {
                asked += it
                Answer(allowed = allow)
            },
        )
        for (name in listOf("weather", "health", Grant.WEB)) assertFalse(switches.set(app.appId, name, on = true))
        // "Not now" on the access screen leaves everything as it was: nothing is on, and nothing was refused for good.
        for (name in listOf("weather", "health", Grant.WEB)) assertNull(state(phone, app, name))
        assertEquals(3, asked.size)

        val words = asked.map { words(it, everything) }
        assertEquals("Let Notes use Weather?", words[0].title)
        assertTrue("Open-Meteo also sees your internet address." in words[0].lines)
        assertEquals("Let Notes read your health data?", words[1].title)
        assertEquals(
            listOf(
                "It gets a summary for each day: the last 30 days, and new days when you open the app.",
                "This app also uses Weather (Open-Meteo). What it reads can be sent there.",
            ),
            words[1].lines,
        )
        assertEquals("Shows your steps.", words[1].reason)
        assertEquals("Let Notes connect to this address?", words[2].title)
        assertEquals(listOf(ADDRESS), words[2].addresses)
        assertEquals("Someone else chose this address.", words[2].lines.last())

        allow = true
        assertTrue(switches.set(app.appId, "weather", on = true))
        assertTrue(switches.set(app.appId, Grant.WEB, on = true))
        assertEquals(GrantState.ALLOWED, state(phone, app, "weather"))
        assertEquals(GrantState.ALLOWED, state(phone, app, Grant.WEB))
        assertEquals(5, asked.size)
        // What is on is not asked about again, and turning off never asks.
        assertTrue(switches.set(app.appId, "weather", on = true))
        assertTrue(switches.set(app.appId, "weather", on = false))
        assertEquals(5, asked.size)
        assertEquals(GrantState.OFF, state(phone, app, "weather"))
        // Turned off, it is a new yes to the same question.
        assertTrue(switches.set(app.appId, "weather", on = true))
        assertEquals(asked[3], asked[5])
    }

    @Test
    fun `the switch's question is the one the page gets, word for word`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.gateway.install(phone.pack(RECORDS, WEATHER, HEALTH, WEB), Arrival.PLAYGROUND)
        val onScreen = mutableListOf<Question>()
        val switches = AccessSwitches(
            phone.gateway,
            Asker {
                onScreen += it
                Answer.NOT_NOW
            },
        )
        for (name in listOf("weather", "health", Grant.WEB)) switches.set(app.appId, name, on = true)
        val page = ScreenBridge(phone.gateway.openScreen(app.appId))
        val load = FakePageLoad()
        var id = 0
        for ((method, params) in listOf(
            "blocks/call" to FORECAST,
            "blocks/call" to STEPS,
            "web/get" to """{"url":"${ADDRESS}x"}""",
        )) {
            page.onMessage("""{"jsonrpc":"2.0","id":${id++},"method":"$method","params":$params}""", load)
            runCurrent()
            phone.asker.answer(Answer.NOT_NOW)
            runCurrent()
        }
        assertEquals(phone.asker.asked.map { words(it, everything) }, onScreen.map { words(it, everything) })
        assertEquals(phone.asker.asked, onScreen)
    }

    private fun kinds(question: Question) = (question as Question.SendPrivate).kinds

    @Test
    fun `health beside an approved address is asked about twice, and keeping apart leaves it off`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        val asked = mutableListOf<Question>()
        var send = false
        val switches =
            AccessSwitches(
                phone.gateway,
                Asker {
                    asked += it
                    Answer(allowed = it !is Question.SendPrivate || send)
                },
            )
        assertTrue(switches.set(app.appId, Grant.WEB, on = true))
        assertTrue(asked.single() is Question.UseAddress)

        assertFalse(switches.set(app.appId, "health", on = true))
        assertTrue(asked[1] is Question.UseBlock)
        assertEquals(setOf("health.steps", "health.sleep"), kinds(asked[2]))
        assertEquals(listOf(ADDRESS), (asked[2] as Question.SendPrivate).addresses)
        // The address stays as it was, and health is not on.
        assertEquals(GrantState.ALLOWED, state(phone, app, Grant.WEB))
        assertTrue(state(phone, app, "health") != GrantState.ALLOWED)

        send = true
        assertTrue(switches.set(app.appId, "health", on = true))
        assertEquals(5, asked.size)
        assertEquals(GrantState.ALLOWED, state(phone, app, "health"))
    }

    @Test
    fun `only the types that are switched on are asked about, and only those that were ticked go on`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        val asked = mutableListOf<Question>()
        var tick: Set<String>? = null
        val switches =
            AccessSwitches(
                phone.gateway,
                Asker {
                    asked += it
                    Answer(allowed = true, operations = tick.takeIf { _ -> it is Question.UseBlock })
                },
            )
        switches.set(app.appId, Grant.WEB, on = true)
        assertTrue(switches.set(app.appId, "health", on = true, operations = setOf("steps")))
        assertEquals(listOf("steps"), (asked[1] as Question.UseBlock).operations.map { it.name })
        assertEquals(setOf("health.steps"), kinds(asked[2]))
        assertEquals(setOf("steps"), phone.store.read { it.grant(app.appId, "health") }!!.operations)

        // The whole block at once has a box for each type that is not on yet. An empty box stays off.
        val other =
            phone.gateway.install(
                phone.pack(RECORDS, HEALTH, name = "Other", id = "dev.miniapp.other"),
                Arrival.MADE_HERE,
            )
        asked.clear()
        tick = setOf("sleep")
        assertTrue(switches.set(other.appId, "health", on = true))
        assertEquals(listOf("steps", "sleep"), (asked.single() as Question.UseBlock).operations.map { it.name })
        assertEquals(setOf("sleep"), phone.store.read { it.grant(other.appId, "health") }!!.operations)
        // Every box empty is no yes at all.
        tick = emptySet()
        assertFalse(switches.set(other.appId, "health", on = true, operations = setOf("steps", "sleep")))
        assertEquals(setOf("sleep"), phone.store.read { it.grant(other.appId, "health") }!!.operations)
    }

    @Test
    fun `a yes to a question that no longer stands turns nothing on, and what stands now is asked`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        val asked = mutableListOf<Question.SendPrivate>()
        val switches = AccessSwitches(
            phone.gateway,
            Asker { question ->
                if (question is Question.SendPrivate) {
                    asked += question
                    // While the person reads the first question, the app comes to hold something more.
                    if (asked.size == 1) phone.store.transaction { tx ->
                        tx.putFacts(app.appId, tx.facts(app.appId).copy(privateKinds = setOf("health.weight")))
                    }
                }
                Answer(allowed = true)
            },
        )
        switches.set(app.appId, Grant.WEB, on = true)
        assertTrue(switches.set(app.appId, "health", on = true))
        assertEquals(2, asked.size)
        assertFalse("health.weight" in asked[0].kinds)
        assertTrue("health.weight" in asked[1].kinds)
        assertEquals(GrantState.ALLOWED, state(phone, app, "health"))
    }

    @Test
    fun `a yes to a switch's question does not count after the app was updated under it`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, WEB)
        val asked = mutableListOf<Question.UseAddress>()
        val other =
            """{"capability":"web","addresses":["https://other.example.org/v2/"],"reason":"Loads the fixtures."}"""
        val switches = AccessSwitches(
            phone.gateway,
            Asker { question ->
                asked += question as Question.UseAddress
                // While the person reads the address, an update brings another one.
                if (asked.size == 1) phone.gateway.install(phone.pack(RECORDS, other, version = 2), Arrival.MADE_HERE)
                Answer(allowed = true)
            },
        )
        assertTrue(switches.set(app.appId, Grant.WEB, on = true))
        assertEquals(listOf(listOf(ADDRESS), listOf("https://other.example.org/v2/")), asked.map { it.addresses })
        assertEquals(GrantState.ALLOWED, state(phone, app, Grant.WEB))
    }

    @Test
    fun `an app that keeps changing is not asked about forever`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        var asked = 0
        val kinds = listOf("health.weight", "health.heart_rate", "health.exercise", "location")
        val switches = AccessSwitches(
            phone.gateway,
            Asker {
                if (it is Question.SendPrivate) {
                    val more = kinds.take(++asked).toSet()
                    phone.store.transaction { tx ->
                        tx.putFacts(app.appId, tx.facts(app.appId).copy(privateKinds = more))
                    }
                }
                Answer(allowed = true)
            },
        )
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
