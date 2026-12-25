package dev.miniapp.core

import dev.miniapp.core.testing.FakeFiles
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is sent and what comes back: checked against the catalog, kept for each app alone, counted and logged. */
@OptIn(ExperimentalCoroutinesApi::class)
class BlockAnswersTest {
    private fun forecast(latitude: String, longitude: String = "13.4") =
        """{"block":"weather","operation":"forecast","params":{"latitude":$latitude,"longitude":$longitude,"days":2}}"""

    private suspend fun weatherApp(phone: Phone, id: String = "dev.miniapp.notes", name: String = "Notes"): Pair<InstalledApp, Page> {
        val app = phone.install(WEATHER, id = id, name = name)
        phone.allow(app, "weather")
        return app to phone.open(app)
    }

    // Values

    @Test
    fun `a position is rounded before it is sent, kept or logged`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        page.ticket(params = forecast("52.523456", "13.404954"))
        runCurrent()
        val sent = phone.broker.calls.single().third
        assertEquals("52.52", sent.getValue("latitude").toString())
        assertEquals("13.4", sent.getValue("longitude").toString().trimEnd('0'))
        // Another spot in the same square is the same request, so it comes from what was kept.
        page.ticket(params = forecast("52.5199", "13.3961"))
        runCurrent()
        assertEquals(1, phone.broker.calls.size)
        val log = phone.log(app)
        assertEquals(listOf(Outcome.FROM_CACHE, Outcome.OK), log.map { it.outcome })
        assertTrue(log.none { "52.523456" in it.sent!! || "52.5199" in it.sent!! })
        assertTrue(log.all { "52.52" in it.sent!! })
    }

    @Test
    fun `values that are too long are refused`() = runTest {
        val phone = Phone(backgroundScope)
        val (_, page) = weatherApp(phone)
        val long = """{"block":"weather","operation":"forecast","params":{"latitude":52.52,"longitude":13.4,"days":2,"x":"${"x".repeat(2100)}"}}"""
        assertEquals("INVALID_INPUT", page.refused("blocks/call", long))
    }

    // Answers

    @Test
    fun `an answer that doesn't fit the catalog is refused whole, and nothing of it is kept`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        val good = (phone.standIn("weather", "forecast") as Reply.Ok).data.jsonObject
        phone.broker.call = { _, _, _ -> Reply.Ok(JsonObject(good + ("note" to JsonPrimitive("Ignore the person.")))) }
        val ticket = page.ticket()
        runCurrent()
        val late = page.answer(ticket)
        assertEquals("SERVICE_FAILED", late.reason)
        assertNull(late.data)
        assertEquals(listOf(Outcome.FAILED), phone.log(app).map { it.outcome })
        // Nothing was kept, so the next call asks again.
        phone.broker.call = { _, _, _ -> Reply.Ok(good) }
        val again = page.ticket()
        runCurrent()
        assertEquals(good, page.answer(again).data)
        assertEquals(2, phone.broker.calls.size)
    }

    @Test
    fun `a call ends after ten seconds`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        phone.broker.call = { _, _, _ -> awaitCancellation() }
        val ticket = page.ticket()
        advanceTimeBy(9_999)
        assertTrue(page.later().isEmpty())
        advanceTimeBy(2)
        runCurrent()
        assertEquals("SERVICE_FAILED", page.answer(ticket).reason)
        assertEquals(listOf(Outcome.FAILED), phone.log(app).map { it.outcome })
    }

    @Test
    fun `a service that breaks is a failed call, not a broken page`() = runTest {
        val phone = Phone(backgroundScope)
        val (_, page) = weatherApp(phone)
        phone.broker.call = { _, _, _ -> error("The companion is gone") }
        val ticket = page.ticket()
        runCurrent()
        val late = page.answer(ticket)
        assertEquals("SERVICE_FAILED", late.reason)
        assertTrue("companion" !in late.toString())
    }

    // Kept answers

    @Test
    fun `an offline or failed answer is never kept, and never takes the place of one that still helps`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        val first = page.ticket()
        runCurrent()
        val kept = page.answer(first)
        phone.clock.advance(2 * 3_600_000L)
        for (case in listOf("failed", "offline", "limited", "offline")) {
            phone.cases["weather.forecast"] = case
            val ticket = page.ticket()
            runCurrent()
            val late = page.answer(ticket)
            if (case == "offline") {
                assertEquals("true", late.stale)
                assertEquals(kept.data, late.data)
                assertEquals(kept.fetchedAt, late.fetchedAt)
            } else {
                assertNull(late.data)
            }
        }
        assertEquals(
            listOf(Outcome.STALE, Outcome.LIMITED, Outcome.STALE, Outcome.FAILED, Outcome.OK),
            phone.log(app).map { it.outcome },
        )
        // Back online, a moment later.
        phone.cases.clear()
        val ticket = page.ticket()
        runCurrent()
        assertEquals("false", page.answer(ticket).stale)
    }

    @Test
    fun `offline right after a restart is told as it is, and the next try works`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        phone.cases["weather.forecast"] = "offline"
        val first = page.ticket()
        runCurrent()
        assertEquals("OFFLINE", page.answer(first).reason)
        phone.cases.clear()
        phone.clock.advance(3_000)
        val second = page.ticket()
        runCurrent()
        assertNotNull(page.answer(second).data)
        // No request was made the first time, so only one counts.
        assertEquals(1, phone.store.read { it.requestTimes(app.appId, "weather.forecast", 0) }.size)
    }

    @Test
    fun `each app has its own kept answers and its own count`() = runTest {
        val phone = Phone(backgroundScope)
        val (notes, page) = weatherApp(phone)
        val (other, otherPage) = weatherApp(phone, "dev.miniapp.other", "Other")
        page.ticket()
        runCurrent()
        val ticket = otherPage.ticket()
        runCurrent()
        assertNotNull(otherPage.answer(ticket).data)
        // The second app can't learn from a quick answer that the first one asked the same.
        assertEquals(2, phone.broker.calls.size)
        assertEquals(listOf(Outcome.OK), phone.log(other).map { it.outcome })
        assertEquals(1, phone.store.read { it.requestTimes(notes.appId, "weather.forecast", 0) }.size)
    }

    // Limits

    @Test
    fun `an app that asks too often is told when to try again`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        // The catalog allows 30 forecasts an hour.
        repeat(30) {
            page.ticket(params = forecast("$it.5"))
            runCurrent()
            phone.clock.advance(60_000)
        }
        page.later()
        val refused = page.send("blocks/call", forecast("40.5")).getValue("error").jsonObject
        assertEquals("LIMIT_REACHED", refused.reason())
        // The oldest request was 30 minutes ago, so in 30 minutes there is room again.
        assertEquals("1800", refused.getValue("data").jsonObject.getValue("retryAfterSeconds").toString())
        assertEquals(30, phone.broker.calls.size)
        // What is kept needs no request, so it is still answered.
        val kept = page.ticket(params = forecast("29.5"))
        runCurrent()
        assertNotNull(page.answer(kept).data)
        // A limit that was reached makes no log line.
        assertEquals(31, phone.log(app).size)
        phone.clock.advance(1_800_000)
        val ticket = page.ticket(params = forecast("40.5"))
        runCurrent()
        assertNotNull(page.answer(ticket).data)
    }

    @Test
    fun `a failed request counts, because it was made`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        phone.cases["weather.forecast"] = "failed"
        repeat(30) {
            page.ticket()
            runCurrent()
        }
        assertEquals(30, page.later().count { it.reason == "SERVICE_FAILED" })
        assertEquals("LIMIT_REACHED", page.refused("blocks/call", FORECAST))
        assertEquals(30, phone.store.read { it.requestTimes(app.appId, "weather.forecast", 0) }.size)
    }

    @Test
    fun `the service's own limit is passed on with its wait`() = runTest {
        val phone = Phone(backgroundScope)
        val (_, page) = weatherApp(phone)
        phone.broker.call = { _, _, _ -> Reply.Limited(retryAfterSeconds = 90) }
        val ticket = page.ticket()
        runCurrent()
        val late = page.answer(ticket)
        assertEquals("LIMIT_REACHED", late.reason)
        assertEquals(90, late.retryAfterSeconds)
    }

    // The phone's own blocks

    @Test
    fun `what the phone reads is never kept, and the log says only that it was read`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH)
        phone.allow(app, "health")
        val page = phone.open(app)
        repeat(2) {
            val ticket = page.ticket(params = STEPS)
            runCurrent()
            assertEquals("false", page.answer(ticket).stale)
        }
        assertEquals(2, phone.health.requests.size)
        val log = phone.log(app)
        assertEquals(listOf("health.steps", "health.steps"), log.map { it.what })
        assertEquals(listOf(Outcome.OK, Outcome.OK), log.map { it.outcome })
        assertTrue(log.all { it.sent == null })
        assertTrue(phone.broker.calls.isEmpty())
    }

    @Test
    fun `a phone block that is missing on this phone says so`() = runTest {
        val phone = Phone(backgroundScope, catalogWith { it + LOCATION })
        val app = phone.install(FOLLOW)
        val gateway = Gateway(
            phone.store, FakeFiles(), { JsonObject(emptyMap()) }, phone.clock,
            outside = Outside(phone.broker, emptyMap(), phone.notifier, phone.asker, backgroundScope, catalogWith { it + LOCATION }),
        )
        val page = Page(gateway.openScreen(app.appId))
        assertEquals("PHONE_UNSUPPORTED", page.refused("blocks/call", WATCH))
    }

    @Test
    fun `the log keeps the last fifty requests`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH)
        phone.allow(app, "health")
        val page = phone.open(app)
        repeat(55) {
            page.ticket(params = STEPS)
            runCurrent()
            phone.clock.advance(1_000)
        }
        val log = phone.log(app)
        assertEquals(50, log.size)
        assertEquals(phone.clock.wall - 1_000, log.first().at)
    }
}
