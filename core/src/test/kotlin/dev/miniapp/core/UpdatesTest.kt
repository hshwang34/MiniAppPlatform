package dev.miniapp.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An update keeps what the person agreed to, and asks about everything that is new. */
@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesTest {
    private val steps =
        """{"capability":"block","name":"health","operations":["steps"],"days":7,"reason":"Shows your steps."}"""

    private suspend fun states(phone: Phone, app: InstalledApp) =
        phone.gateway.appAccess(app.appId).blocks.associate { it.name to it.state }

    @Test
    fun `grants for what the update still asks for are kept, and so are the kept answers`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER, HEALTH)
        phone.allow(app, "weather", "health")
        phone.open(app).ticket()
        runCurrent()
        val before = phone.grant(app, "health")
        val updated = phone.install(WEATHER, HEALTH, versionCode = 2)
        assertEquals(mapOf("weather" to AccessState.ALLOWED, "health" to AccessState.ALLOWED), states(phone, updated))
        assertEquals(before, phone.grant(updated, "health"))
        val page = phone.open(updated)
        val ticket = page.ticket()
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        assertEquals(1, phone.broker.calls.size)
        assertTrue(phone.asker.asked.isEmpty())
    }

    @Test
    fun `a new block was never asked`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER)
        phone.allow(app, "weather")
        val updated = phone.install(WEATHER, HEALTH, versionCode = 2)
        assertEquals(mapOf("weather" to AccessState.ALLOWED, "health" to AccessState.NOT_ASKED), states(phone, updated))
    }

    @Test
    fun `a new health type is asked by itself, and the others go on`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(steps)
        phone.allow(app, "health")
        val decidedAt = phone.grant(app, "health")!!.decidedAt
        phone.clock.advance(86_400_000)
        val updated = phone.install(steps.replace("[\"steps\"]", "[\"steps\",\"sleep\"]"), versionCode = 2)
        val page = phone.open(updated)
        val first = page.ticket(params = STEPS.replace("2026-07-10", "2026-07-12").replace("2026-07-16", "2026-07-17"))
        runCurrent()
        assertNotNull(page.answer(first).data)
        assertTrue(phone.asker.asked.isEmpty())
        val second = page.ticket(params = SLEEP.replace("2026-07-10", "2026-07-12"))
        runCurrent()
        assertEquals(listOf("sleep"), (phone.asker.question as Question.UseBlock).operations.map { it.name })
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertNotNull(page.answer(second).data)
        val grant = phone.grant(updated, "health")!!
        assertEquals(setOf("steps", "sleep"), grant.operations)
        // Each type counts its days from its own yes: steps from the first day, sleep from a day later.
        assertEquals(decidedAt, grant.decidedAt("steps"))
        assertEquals(phone.clock.wall, grant.decidedAt("sleep"))
        assertEquals("INVALID_INPUT", page.refused("blocks/call", SLEEP.replace("2026-07-10", "2026-07-09")))
        val early = page.ticket(params = STEPS.replace("2026-07-10", "2026-07-09"))
        runCurrent()
        assertNotNull(page.answer(early).data)
        assertEquals(
            listOf("2026-07-09", "2026-07-10", "2026-07-09"),
            phone.health.requests.map { it.firstDay.toString() },
        )
    }

    @Test
    fun `a health type the person turns on later reads back from that day's yes, not from the first one`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(steps.replace("[\"steps\"]", "[\"steps\",\"sleep\"]"))
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("steps"))
        phone.clock.advance(3 * 86_400_000L)
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("steps", "sleep"))
        val page = phone.open(app)
        // Seven days before each yes: the 9th for steps, the 12th for sleep.
        assertEquals("INVALID_INPUT", page.refused("blocks/call", SLEEP.replace("2026-07-10", "2026-07-11")))
        val sleep = page.ticket(params = SLEEP.replace("2026-07-10", "2026-07-12"))
        val walked = page.ticket(params = STEPS.replace("2026-07-10", "2026-07-09"))
        runCurrent()
        assertEquals(setOf(sleep, walked), page.later().filter { it.data != null }.map { it.ticket }.toSet())
        // Turned off and on again, a type starts from the new yes.
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("sleep"))
        phone.clock.advance(86_400_000L)
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("steps", "sleep"))
        assertEquals("INVALID_INPUT", page.refused("blocks/call", STEPS.replace("2026-07-10", "2026-07-12")))
        assertEquals("INVALID_INPUT", page.refused("blocks/call", SLEEP.replace("2026-07-10", "2026-07-11")))
    }

    @Test
    fun `a type the person left off stays off when another one is added`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH)
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("steps"))
        val more = HEALTH.replace("[\"steps\",\"sleep\"]", "[\"steps\",\"sleep\",\"weight\"]")
        val updated = phone.install(more, versionCode = 2)
        val page = phone.open(updated)
        assertEquals("ACCESS_OFF", page.refused("blocks/call", SLEEP))
        page.ticket(params = SLEEP.replace("sleep", "weight"))
        runCurrent()
        assertEquals(listOf("weight"), (phone.asker.question as Question.UseBlock).operations.map { it.name })
    }

    @Test
    fun `a longer period counts as never asked, and a shorter one keeps the grant`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(steps)
        phone.allow(app, "health")
        val shorter = phone.install(steps.replace("\"days\":7", "\"days\":3"), versionCode = 2)
        assertEquals(mapOf("health" to AccessState.ALLOWED), states(phone, shorter))
        val longer = phone.install(steps.replace("\"days\":7", "\"days\":30"), versionCode = 3)
        assertEquals(mapOf("health" to AccessState.NOT_ASKED), states(phone, longer))
        assertNull(phone.grant(longer, "health"))
    }

    @Test
    fun `a changed address is asked again, with the question about sending`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.allow(app, "health")
        phone.allowSending(app)
        phone.allow(app, Grant.WEB)
        val updated = phone.install(HEALTH, WEB.replace("/v1/", "/v2/"), versionCode = 2)
        assertEquals(mapOf("health" to AccessState.ALLOWED, Grant.WEB to AccessState.NOT_ASKED), states(phone, updated))
        assertNull(phone.facts(updated).sending)
        assertEquals(setOf("health.steps", "health.sleep"), phone.facts(updated).privateKinds)
        val page = phone.open(updated)
        page.ticket("web/get", """{"url":"https://api.example.org/v2/fixtures"}""")
        runCurrent()
        assertEquals(listOf("https://api.example.org/v2/"), (phone.asker.question as Question.UseAddress).addresses)
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertTrue(phone.asker.question is Question.SendPrivate)
        assertTrue(phone.broker.urls.isEmpty())
    }

    @Test
    fun `what the update drops loses its grant and what was kept from it`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEATHER)
        phone.allow(app, "weather")
        phone.open(app).ticket()
        runCurrent()
        assertEquals(1, phone.broker.calls.size)
        val without = phone.install(RECORDS, versionCode = 2)
        assertNull(phone.grant(without, "weather"))
        val back = phone.install(RECORDS, WEATHER, versionCode = 3)
        assertEquals(mapOf("weather" to AccessState.NOT_ASKED), states(phone, back))
        phone.allow(back, "weather")
        val page = phone.open(back)
        val ticket = page.ticket()
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        // Asked again, though the old answer would still have been fresh.
        assertEquals(2, phone.broker.calls.size)
    }

    @Test
    fun `an update that asks for more still turns assistant access off`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEATHER)
        phone.gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        phone.install(RECORDS, WEATHER, versionCode = 2)
        assertEquals(AssistantAccess(read = true, change = true), phone.gateway.assistantAccess(app.appId))
        phone.install(RECORDS, WEATHER, HEALTH, versionCode = 3)
        assertEquals(AssistantAccess(), phone.gateway.assistantAccess(app.appId))
    }

    @Test
    fun `an app whose old description can't be read any more is asked about everything again`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(WEATHER, WEB)
        phone.allow(app, "weather", Grant.WEB)
        phone.store.transaction { it.putApp(app.copy(manifestText = "{}")) }
        val updated = phone.install(WEATHER, WEB, versionCode = 2)
        assertEquals(
            mapOf("weather" to AccessState.NOT_ASKED, Grant.WEB to AccessState.NOT_ASKED),
            states(phone, updated),
        )
    }
}
