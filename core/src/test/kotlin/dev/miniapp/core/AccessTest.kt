package dev.miniapp.core

import dev.miniapp.core.testing.FakePageLoad
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an app may use: only what it declared, the person allowed and a visible screen asks for. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccessTest {
    private val everyMethod = listOf(
        "access/list" to "{}",
        "blocks/call" to FORECAST,
        "blocks/stop" to """{"watch":"made-up"}""",
        "web/get" to FIXTURES,
        "notifications/set" to """{"id":"a","text":"Run","at":"2026-07-16T19:00","repeat":"none"}""",
        "notifications/list" to "{}",
        "notifications/cancel" to """{"id":"a"}""",
    )

    // Declared

    @Test
    fun `what the app did not declare is refused, whatever the person allowed elsewhere`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val page = phone.open(app)
        assertEquals("APP_ACCESS_MISSING", page.refused("blocks/call", STEPS))
        assertEquals(
            "APP_ACCESS_MISSING",
            page.refused("blocks/call", """{"block":"weather","operation":"made_up","params":{}}"""),
        )
        assertEquals("APP_ACCESS_MISSING", page.refused("blocks/call", WATCH))
        assertEquals("APP_ACCESS_MISSING", page.refused("web/get", FIXTURES))
        assertRefusal(RefusalCode.APP_ACCESS_MISSING) { phone.gateway.setBlockAccess(app.appId, "health", on = true) }
        assertRefusal(RefusalCode.APP_ACCESS_MISSING) { phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = true) }
        assertTrue(phone.broker.calls.isEmpty() && phone.health.requests.isEmpty())
    }

    // Visible

    @Test
    fun `a tool run gets none of it, whatever its page sends`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEATHER, WEB)
        phone.allow(app, "weather", Grant.WEB)
        phone.gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        val reasons = mutableListOf<String?>()
        phone.toolCode = { call ->
            for ((method, params) in everyMethod + everyMethod.map { it.first to "7" }) {
                val text = """{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""
                reasons += json.parseToJsonElement(call.onMessage(text, FakePageLoad())!!).jsonObject["error"]?.reason()
            }
            JsonObject(emptyMap())
        }
        phone.gateway.callTool(app.appId, "read", JsonObject(emptyMap()))
        assertEquals(List(14) { "NEEDS_SCREEN" }, reasons)
        assertTrue(phone.broker.calls.isEmpty() && phone.broker.urls.isEmpty() && phone.notifier.scheduled.isEmpty())
    }

    @Test
    fun `a page that only draws the tile gets none of it`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEATHER, WEB)
        phone.allow(app, "weather", Grant.WEB)
        // The app was opened before, so only the missing screen stands in the way.
        phone.open(app)
        val tile = Page(phone.gateway.openTile(app.appId))
        for ((method, params) in everyMethod) assertEquals(method, "NEEDS_SCREEN", tile.refused(method, params))
        assertNotNull(tile.result("records/list", """{"type":"note"}"""))
        assertEquals("TOOL_READ_ONLY", tile.refused("records/create", """{"type":"note","data":{"text":"x"}}"""))
        runCurrent()
        assertTrue(phone.broker.calls.isEmpty() && phone.broker.urls.isEmpty() && phone.notifier.scheduled.isEmpty())
    }

    @Test
    fun `a screen that the person can't see gets nothing until it shows again`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val page = phone.open(app)
        page.session.hide()
        for ((method, params) in everyMethod) assertEquals(method, "NEEDS_SCREEN", page.refused(method, params))
        page.session.show()
        val ticket = page.ticket()
        runCurrent()
        assertNotNull(page.answer(ticket).data)
    }

    @Test
    fun `an answer that comes in after the screen was covered is not handed over`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val answer = CompletableDeferred<Reply>()
        phone.broker.call = { _, _, _ -> answer.await() }
        val page = phone.open(app)
        val ticket = page.ticket()
        runCurrent()
        page.session.hide()
        answer.complete(phone.standIn("weather", "forecast"))
        runCurrent()
        val late = page.answer(ticket)
        assertEquals("NEEDS_SCREEN", late.reason)
        assertNull(late.data)
    }

    // Asking

    @Test
    fun `the first use asks once, and only the calls that need the answer wait`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER, HEALTH, arrival = Arrival.FILE)
        val page = phone.open(app)
        val first = page.ticket()
        val second = page.ticket()
        runCurrent()
        val question = phone.asker.question as Question.UseBlock
        assertEquals("weather", question.block.name)
        assertEquals(listOf("forecast", "past_days"), question.operations.map { it.name })
        assertEquals("Shows the weather.", question.reason)
        assertNull(question.days)
        assertFalse(question.hasOwnAddress)
        // Everything else goes on while the question is open, and listing never asks.
        assertTrue("not_asked" in page.result("access/list").toString())
        assertTrue(page.later().isEmpty())
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        val later = page.later()
        assertEquals(setOf(first, second), later.map { it.ticket }.toSet())
        assertTrue(later.all { it.data != null })
        assertEquals(1, phone.asker.asked.size)
        val grant = phone.grant(app, "weather")!!
        assertEquals(GrantState.ALLOWED, grant.state)
        assertEquals(setOf("forecast", "past_days"), grant.operations)
        assertEquals(phone.clock.wall, grant.decidedAt)
    }

    @Test
    fun `not now is saved as off, and the app can't bring the question back`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        val page = phone.open(app)
        val ticket = page.ticket()
        runCurrent()
        phone.asker.answer(Answer.NOT_NOW)
        runCurrent()
        assertEquals("ACCESS_OFF", page.answer(ticket).reason)
        assertEquals(GrantState.OFF, phone.grant(app, "weather")!!.state)
        assertEquals("ACCESS_OFF", page.refused("blocks/call", FORECAST))
        page.reload()
        assertEquals("ACCESS_OFF", page.refused("blocks/call", FORECAST))
        assertEquals("ACCESS_OFF", phone.open(app).refused("blocks/call", FORECAST))
        runCurrent()
        assertEquals(1, phone.asker.asked.size)
        assertTrue(phone.broker.calls.isEmpty())
        // Only the person turns it on again.
        phone.allow(app, "weather")
        val again = page.ticket()
        runCurrent()
        assertNotNull(page.answer(again).data)
    }

    @Test
    fun `leaving the screen while the question is open saves nothing, and it is asked again`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        val page = phone.open(app)
        page.ticket()
        runCurrent()
        assertNotNull(phone.asker.question)
        // Another screen, another activity or an intent took the screen away. Nobody said "Not now".
        page.session.close()
        runCurrent()
        assertNull(phone.asker.question)
        assertEquals(1, phone.asker.closed)
        assertNull(phone.grant(app, "weather"))
        assertTrue(page.later().isEmpty())
        // So the question comes again, and a yes then works.
        val again = phone.open(app)
        val ticket = again.ticket()
        runCurrent()
        assertEquals(2, phone.asker.asked.size)
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertNotNull(again.answer(ticket).data)
    }

    @Test
    fun `a page that ends its own load while the question is open has said not now`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        val page = phone.open(app)
        page.ticket()
        runCurrent()
        assertNotNull(phone.asker.question)
        // The host saw the load end, and the new page sends nothing. Otherwise an app could close every question
        // by loading itself again, and ask until the person gives in.
        page.session.pageLoadEnded(page.load)
        runCurrent()
        assertNull(phone.asker.question)
        assertEquals(GrantState.OFF, phone.grant(app, "weather")!!.state)
        // Leaving after that changes nothing about it.
        page.session.close()
        runCurrent()
        assertEquals(GrantState.OFF, phone.grant(app, "weather")!!.state)
        assertEquals("ACCESS_OFF", phone.open(app).refused("blocks/call", FORECAST))
        assertEquals(1, phone.asker.asked.size)
    }

    // The person's own switch

    @Test
    fun `a remix is asked about as someone else's app, and stays one through versions that don't say so`() = runTest {
        suspend fun Phone.someoneElses(app: InstalledApp) =
            (gateway.switchQuestion(app.appId, Grant.WEB) as Question.UseAddress).chosenBySomeoneElse

        // A remix from Studio.
        val phone = Phone(backgroundScope)
        val remix = phone.install(WEB, arrival = Arrival.REMIX)
        assertTrue(phone.someoneElses(remix))
        assertEquals(Arrival.REMIX, phone.facts(remix).arrival)
        // Its next version comes from Studio without the mark. It is still someone else's.
        val next = phone.install(WEB, versionCode = 2, arrival = Arrival.MADE_HERE)
        assertEquals(remix.appId, next.appId)
        assertTrue(phone.someoneElses(next))
        assertEquals(Arrival.REMIX, phone.facts(next).arrival)

        // The other way round: the person's own app, and then a version that was made from someone else's.
        val other = Phone(backgroundScope)
        val own = other.install(WEB, arrival = Arrival.MADE_HERE)
        assertFalse(other.someoneElses(own))
        val remixed = other.install(WEB, versionCode = 2, arrival = Arrival.REMIX)
        assertTrue(other.someoneElses(remixed))
    }

    @Test
    fun `the switch on the access screen has the question that the page would get`() = runTest {
        for (arrival in listOf(Arrival.MADE_HERE, Arrival.FILE)) {
            val phone = Phone(backgroundScope)
            val app = phone.install(WEATHER, HEALTH, WEB, arrival = arrival)
            val forSwitch = listOf("weather", "health", Grant.WEB).map { phone.gateway.switchQuestion(app.appId, it)!! }
            val page = phone.open(app)
            for ((method, params) in listOf("blocks/call" to FORECAST, "blocks/call" to STEPS, "web/get" to FIXTURES)) {
                page.ticket(method, params)
                runCurrent()
                phone.asker.answer(Answer.NOT_NOW)
                runCurrent()
            }
            assertEquals(forSwitch, phone.asker.asked)
            // Among it: who chose the address, the period, and where else the data can go.
            assertEquals(arrival != Arrival.MADE_HERE, (forSwitch[2] as Question.UseAddress).chosenBySomeoneElse)
            val health = forSwitch[1] as Question.UseBlock
            assertEquals(30, health.days)
            assertEquals(listOf("weather"), health.alsoUses.map { it.name })
            assertTrue(health.hasOwnAddress)
        }
    }

    @Test
    fun `the switch asks only about what it adds, and about nothing when it adds nothing`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER, HEALTH, WEB)
        val one = phone.gateway.switchQuestion(app.appId, "health", setOf("sleep")) as Question.UseBlock
        assertEquals(listOf("sleep"), one.operations.map { it.name })
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("sleep"), shown = one)
        assertNull(phone.gateway.switchQuestion(app.appId, "health", setOf("sleep")))
        val more = phone.gateway.switchQuestion(app.appId, "health", setOf("sleep", "steps")) as Question.UseBlock
        assertEquals(listOf("steps"), more.operations.map { it.name })
        // An app without private data, so that its address needs no second question about sending.
        val open = phone.install(WEATHER, WEB, id = "dev.miniapp.open", name = "Open")
        phone.allow(open, "weather", Grant.WEB)
        assertNull(phone.gateway.switchQuestion(open.appId, "weather"))
        assertNull(phone.gateway.switchQuestion(open.appId, Grant.WEB))
        // Switched off, it is asked about again in full.
        phone.gateway.setBlockAccess(open.appId, Grant.WEB, on = false)
        assertNotNull(phone.gateway.switchQuestion(open.appId, Grant.WEB))
        // What the app never asked for has no switch.
        val plain = phone.install(RECORDS, id = "dev.miniapp.plain", name = "Plain")
        for (name in listOf("weather", Grant.WEB)) {
            assertEquals("APP_ACCESS_MISSING", refusalOf { phone.gateway.switchQuestion(plain.appId, name) })
        }
    }

    @Test
    fun `a yes to a switch's question does not count for an update of the app`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        val shown = phone.gateway.switchQuestion(app.appId, "weather")
        // The update asks for the same block, perhaps with other words around it.
        phone.install(WEATHER, RECORDS, versionCode = 2)
        assertEquals(
            "ACCESS_OFF",
            refusalOf { phone.gateway.setBlockAccess(app.appId, "weather", on = true, shown = shown) },
        )
        assertNull(phone.grant(app, "weather"))
        val now = phone.gateway.switchQuestion(app.appId, "weather")
        phone.gateway.setBlockAccess(app.appId, "weather", on = true, shown = now)
        assertEquals(GrantState.ALLOWED, phone.grant(app, "weather")!!.state)
    }

    private suspend fun refusalOf(call: suspend () -> Unit): String? = try {
        call()
        null
    } catch (e: Refusal) {
        e.code.name
    }

    @Test
    fun `loading the page again while the question is open counts as not now too`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        val page = phone.open(app)
        page.ticket()
        runCurrent()
        page.reload()
        // The first message of the new load ends the question. Its own call waits for that, and is told the answer.
        val ticket = page.ticket()
        runCurrent()
        assertEquals("ACCESS_OFF", page.answer(ticket).reason)
        assertEquals(1, phone.asker.asked.size)
        assertEquals(1, phone.asker.closed)
        assertEquals("ACCESS_OFF", page.refused("blocks/call", FORECAST))
    }

    @Test
    fun `an app has one question at a time`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER, HEALTH)
        val page = phone.open(app)
        val weather = page.ticket()
        val steps = page.ticket(params = STEPS)
        runCurrent()
        // The fake fails when a second question opens over the first.
        assertEquals(1, phone.asker.asked.size)
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertEquals(listOf(weather), page.later().map { it.ticket })
        val second = phone.asker.question as Question.UseBlock
        assertEquals("health", second.block.name)
        assertEquals(30, second.days)
        assertEquals(listOf("weather"), second.alsoUses.map { it.name })
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertEquals(listOf(steps), page.later().map { it.ticket })
    }

    @Test
    fun `a raised consent number counts as never asked`() = runTest {
        val raised = catalogWith { blocks ->
            blocks.map {
                if (it.getValue("name").toString() == "\"weather\"") JsonObject(
                    it + ("consent" to json.parseToJsonElement("2")),
                ) else it
            }
        }
        val phone = Phone(backgroundScope, raised)
        val app = phone.install(WEATHER)
        val old =
            Grant(
                app.appId,
                "weather",
                GrantState.ALLOWED,
                setOf("forecast", "past_days"),
                setOf("forecast", "past_days"),
                consent = 1,
                decidedAt = 5,
            )
        phone.store.transaction { it.putGrant(old) }
        val page = phone.open(app)
        assertTrue("not_asked" in page.result("access/list").toString())
        page.ticket()
        runCurrent()
        assertNotNull(phone.asker.question)
        assertTrue(phone.broker.calls.isEmpty())
        // The same for an answer that was "off".
        phone.asker.answer(Answer.NOT_NOW)
        runCurrent()
        assertEquals(2, phone.grant(app, "weather")!!.consent)
        phone.store.transaction { it.putGrant(old.copy(state = GrantState.OFF)) }
        page.ticket()
        runCurrent()
        assertEquals(2, phone.asker.asked.size)
    }

    // The person's switch

    @Test
    fun `the person's switch takes effect at the next call`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val page = phone.open(app)
        phone.gateway.setBlockAccess(app.appId, "weather", on = false)
        assertEquals("ACCESS_OFF", page.refused("blocks/call", FORECAST))
        phone.gateway.setBlockAccess(app.appId, "weather", on = true)
        val ticket = page.ticket()
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        val access = phone.gateway.appAccess(app.appId)
        assertEquals(
            listOf(
                BlockAccess(
                    "weather",
                    listOf("forecast", "past_days"),
                    AccessState.ALLOWED,
                    listOf("forecast", "past_days"),
                ),
            ),
            access.blocks,
        )
    }

    @Test
    fun `a right that goes off while a call waits means no data, and nothing is kept`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val answer = CompletableDeferred<Reply>()
        phone.broker.call = { _, _, _ -> answer.await() }
        val page = phone.open(app)
        val ticket = page.ticket()
        runCurrent()
        phone.gateway.setBlockAccess(app.appId, "weather", on = false)
        // The call is told at once, and not only when the service answers.
        val late = page.answer(ticket)
        assertEquals("ACCESS_OFF", late.reason)
        assertNull(late.data)
        answer.complete(phone.standIn("weather", "forecast"))
        runCurrent()
        assertTrue(page.later().isEmpty())
        // The place is free again.
        assertEquals("ACCESS_OFF", page.refused("blocks/call", FORECAST))
        // Nothing was kept from it: turned on again, the same call asks the service again.
        phone.gateway.setBlockAccess(app.appId, "weather", on = true)
        phone.broker.call = { block, operation, _ -> phone.standIn(block, operation) }
        page.ticket()
        runCurrent()
        assertEquals(2, phone.broker.calls.size)
        assertEquals(listOf(Outcome.OK, Outcome.SENT), phone.log(app).map { it.outcome })
    }

    @Test
    fun `an update of the app while a call waits means no data`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val answer = CompletableDeferred<Reply>()
        phone.broker.call = { _, _, _ -> answer.await() }
        val page = phone.open(app)
        val ticket = page.ticket()
        runCurrent()
        phone.install(WEATHER, versionCode = 2)
        answer.complete(phone.standIn("weather", "forecast"))
        runCurrent()
        val late = page.answer(ticket)
        assertEquals("APP_UPDATED", late.reason)
        assertNull(late.data)
    }

    // Health

    @Test
    fun `the person ticks health types, and each is on or off by itself`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH)
        val page = phone.open(app)
        val ticket = page.ticket(params = STEPS)
        runCurrent()
        assertEquals(listOf("steps", "sleep"), (phone.asker.question as Question.UseBlock).operations.map { it.name })
        phone.asker.answer(Answer(allowed = true, operations = setOf("steps")))
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        assertEquals("ACCESS_OFF", page.refused("blocks/call", SLEEP))
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("sleep"))
        assertEquals("ACCESS_OFF", page.refused("blocks/call", STEPS))
        val sleep = page.ticket(params = SLEEP)
        runCurrent()
        assertNotNull(page.answer(sleep).data)
        // Ticking nothing is "off".
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = emptySet())
        assertEquals(GrantState.OFF, phone.grant(app, "health")!!.state)
    }

    @Test
    fun `health reaches back only the days the app declared, counted from the person's yes`() = runTest {
        val phone = Phone(backgroundScope)
        val week = HEALTH.replace("\"days\":30", "\"days\":7")
        val app = phone.install(week)
        phone.allow(app, "health")
        val page = phone.open(app)
        fun steps(from: String, to: String) =
            """{"block":"health","operation":"steps","params":{"from":"$from","to":"$to"}}"""
        assertEquals("INVALID_INPUT", page.refused("blocks/call", steps("2026-07-08", "2026-07-16")))
        assertEquals("INVALID_INPUT", page.refused("blocks/call", steps("2026-07-10", "2026-07-17")))
        assertEquals("INVALID_INPUT", page.refused("blocks/call", steps("2026-07-12", "2026-07-11")))
        assertEquals("INVALID_INPUT", page.refused("blocks/call", steps("2026-02-30", "2026-07-11")))
        assertTrue(phone.health.requests.isEmpty())
        // Ten days later the first day is still the same one: seven days before the yes.
        phone.clock.advance(10 * 86_400_000L)
        val ticket = page.ticket(params = steps("2026-07-09", "2026-07-26"))
        runCurrent()
        val request = phone.health.requests.single()
        assertEquals("2026-07-09", request.firstDay.toString())
        assertEquals("steps", request.operation)
        // The phone may give fewer days than were asked for. That is an answer, not a failure.
        assertNotNull(page.answer(ticket).data)
    }

    // Questions and the screen

    @Test
    fun `a question goes away when the screen is hidden, and nothing is saved as an answer`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER, HEALTH)
        val page = phone.open(app)
        val open = page.ticket()
        // This one waits in the line for its own question.
        val queued = page.ticket(params = STEPS)
        runCurrent()
        assertNotNull(phone.asker.question)
        page.session.hide()
        runCurrent()
        assertNull(phone.asker.question)
        assertEquals(1, phone.asker.closed)
        assertEquals(1, phone.asker.asked.size)
        val told = page.later()
        assertEquals(setOf(open, queued), told.map { it.ticket }.toSet())
        assertTrue(told.all { it.reason == "NEEDS_SCREEN" })
        // Nobody said "Not now", so nothing says so.
        assertNull(phone.grant(app, "weather"))
        assertNull(phone.grant(app, "health"))
        page.session.show()
        assertTrue("not_asked" in page.result("access/list").toString())
        val again = page.ticket()
        runCurrent()
        assertEquals("weather", (phone.asker.question as Question.UseBlock).block.name)
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertNotNull(page.answer(again).data)
    }

    @Test
    fun `hiding the screen at the question about sending saves nothing either`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        val page = phone.open(app)
        page.ticket("web/get", FIXTURES)
        runCurrent()
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertTrue(phone.asker.question is Question.SendPrivate)
        page.session.hide()
        runCurrent()
        assertNull(phone.asker.question)
        assertNull(phone.grant(app, Grant.WEB))
        assertNull(phone.facts(app).sending)
    }

    @Test
    fun `nothing is asked on a screen that was hidden before the question came up`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        val page = phone.open(app)
        // The call got its ticket while the screen was shown.
        val ticket = page.ticket()
        page.session.hide()
        runCurrent()
        assertTrue(phone.asker.asked.isEmpty())
        assertEquals("NEEDS_SCREEN", page.answer(ticket).reason)
        assertNull(phone.grant(app, "weather"))
    }

    @Test
    fun `the second question is not asked on a screen that was hidden meanwhile`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        val page = phone.open(app)
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        // Answered and hidden in the same moment.
        phone.asker.answer(Answer(allowed = true))
        page.session.hide()
        runCurrent()
        assertEquals(1, phone.asker.asked.size)
        assertEquals("NEEDS_SCREEN", page.later().single { it.ticket == ticket }.reason)
        assertNull(phone.grant(app, Grant.WEB))
    }

    @Test
    fun `an answer that was given is saved, whatever ends the call right after`() = runTest {
        var atNextSave: (() -> Unit)? = null
        val phone = Phone(backgroundScope, wrap = { memory ->
            object : Store by memory {
                override suspend fun <T> transaction(block: suspend (Transaction) -> T): T {
                    atNextSave?.also { atNextSave = null }?.invoke()
                    return memory.transaction(block)
                }
            }
        })
        val app = phone.install(WEATHER)
        val page = phone.open(app)
        page.ticket()
        runCurrent()
        atNextSave = { page.session.close() }
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertNull(atNextSave)
        assertEquals(GrantState.ALLOWED, phone.grant(app, "weather")!!.state)
    }
}
