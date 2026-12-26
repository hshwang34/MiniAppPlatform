package dev.miniapp.core

import dev.miniapp.core.testing.FakeFiles
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
        // That adds no line. It is counted on the line of the request.
        val line = phone.log(app).single()
        assertEquals(Outcome.OK, line.outcome)
        assertEquals(2, line.times)
        assertTrue("52.523456" !in line.sent!! && "52.5199" !in line.sent)
        assertEquals("""{"days":2,"latitude":52.52,"longitude":13.4}""", line.sent)
    }

    @Test
    fun `a number that is short to write and huge to work out is answered at once`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        val ticket = page.ticket(params = forecast("1e-500000000"))
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        assertEquals("0", phone.broker.calls.single().third.getValue("latitude").toString())
        assertEquals("""{"days":2,"latitude":0,"longitude":13.4}""", phone.log(app).single().sent)
        // A number of almost 2 KB is rounded like any other, or refused. It is never passed on as it was written.
        val long = page.send("blocks/call", forecast("52." + "5".repeat(1900)))
        runCurrent()
        if (long["error"] == null) {
            assertNotNull(page.later().single().data)
            assertEquals("52.56", phone.broker.calls.last().third.getValue("latitude").toString())
        } else {
            assertEquals("INVALID_INPUT", long["error"]!!.reason())
        }
        assertTrue(phone.log(app).all { it.sent!!.length < 60 })
        assertTrue(phone.broker.calls.all { it.third.toString().length < 60 })
    }

    @Test
    fun `however a number is written, it is the same request`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        for ((latitude, longitude) in listOf("52.52" to "13.4", "52.520" to "13.40", "5252e-2" to "134E-1", "0.5252e2" to "1.34e+1")) {
            val ticket = page.ticket(params = forecast(latitude, longitude))
            runCurrent()
            assertNotNull(latitude, page.answer(ticket).data)
        }
        assertEquals(1, phone.broker.calls.size)
        assertEquals("""{"days":2,"latitude":52.52,"longitude":13.4}""", JsonObject(phone.broker.calls.single().third.toSortedMap()).toString())
        assertEquals(4, phone.log(app).single().times)
    }

    @Test
    fun `every number gets its one plain form`() {
        val written = """{"a":1.0,"b":1e2,"c":-0.0,"d":0.10,"e":"1.0","f":[2.50,{"g":1e-500000000}],"h":true,"i":null,"j":-7,"k":1.5E1}"""
        assertEquals(
            """{"a":1,"b":100,"c":0,"d":0.1,"e":"1.0","f":[2.5,{"g":0}],"h":true,"i":null,"j":-7,"k":15}""",
            canonical(json.parseToJsonElement(written)).toString(),
        )
        // A number that can't be held is refused, and not passed on as it was written.
        for (huge in listOf("1e500000000", "9".repeat(1900))) {
            assertEquals(RefusalCode.INVALID_INPUT, runCatching { canonical(json.parseToJsonElement(huge)) }.exceptionOrNull().let { (it as Refusal).code })
        }
    }

    @Test
    fun `values that are too long are refused`() = runTest {
        val phone = Phone(backgroundScope)
        val (_, page) = weatherApp(phone)
        val long = """{"block":"weather","operation":"forecast","params":{"latitude":52.52,"longitude":13.4,"days":2,"x":"${"x".repeat(2100)}"}}"""
        assertEquals("INVALID_INPUT", page.refused("blocks/call", long))
    }

    @Test
    fun `an answer from before midnight is asked for again, on the phone's clock`() = runTest {
        // 23:50 in Berlin.
        val phone = Phone(backgroundScope, now = "2026-07-14T21:50:00", zone = java.time.ZoneId.of("Europe/Berlin"))
        val (_, page) = weatherApp(phone)
        suspend fun ask() { page.ticket(); runCurrent() }
        ask()
        phone.clock.wall += 9 * 60_000L
        ask()
        assertEquals(1, phone.broker.calls.size)
        phone.clock.wall += 2 * 60_000L
        ask()
        assertEquals(2, phone.broker.calls.size)
    }

    // Answers

    @Test
    fun `a companion that can't be asked fails with words about what to do`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        phone.broker.call = { _, _, _ -> Reply.Unavailable("Update MiniApps and MiniApps Assistant to the same version.") }
        val ticket = page.ticket()
        runCurrent()
        val late = page.answer(ticket)
        assertEquals("SERVICE_FAILED", late.reason)
        assertNull(late.data)
        assertTrue("same version" in late.error.toString())
        assertEquals(listOf(Outcome.FAILED), phone.log(app).map { it.outcome })
    }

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
        // The two offline tries asked nobody, so they share one line.
        val log = phone.log(app)
        assertEquals(listOf(Outcome.LIMITED, Outcome.OFFLINE, Outcome.FAILED, Outcome.OK), log.map { it.outcome })
        assertEquals(listOf(1, 2, 1, 1), log.map { it.times })
        assertNull(log[1].sent)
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
        // A limit that was reached makes no log line, and an answer from what was kept doesn't either.
        assertEquals(30, phone.log(app).size)
        assertEquals(2, phone.log(app).first().times)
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

    // The log

    @Test
    fun `asking for what is kept, or asking while offline, can't push real requests out of the log`() = runTest {
        val phone = Phone(backgroundScope)
        val (app, page) = weatherApp(phone)
        val first = page.ticket()
        runCurrent()
        assertNotNull(page.answer(first).data)
        phone.clock.advance(1_000)
        repeat(200) {
            page.ticket()
            runCurrent()
            page.later()
        }
        val kept = phone.log(app).single()
        assertEquals(201, kept.times)
        assertEquals(phone.clock.wall - 1_000, kept.at)
        assertEquals(phone.clock.wall, kept.lastAt)
        // Offline, with other values each time.
        phone.cases["weather.forecast"] = "offline"
        repeat(100) {
            page.ticket(params = forecast("${it % 80}.5"))
            runCurrent()
            page.later()
        }
        val log = phone.log(app)
        assertEquals(listOf(Outcome.OFFLINE, Outcome.OK), log.map { it.outcome })
        assertEquals(100, log.first().times)
        // What was asked for while offline is not in the log, because nobody was sent it.
        assertNull(log.first().sent)
        assertEquals(1, phone.store.read { it.requestTimes(app.appId, "weather.forecast", 0) }.size)
    }

    @Test
    fun `requests to the app's own address keep their own fifty lines`() = runTest {
        val phone = Phone(backgroundScope)
        phone.broker.get = { Reply.Ok(json.parseToJsonElement("""{"fixtures":[]}""")) }
        val app = phone.install(WEATHER, HEALTH, WEB)
        phone.allow(app, "weather", "health")
        phone.allowSending(app)
        phone.allow(app, Grant.WEB)
        val page = phone.open(app)
        repeat(3) {
            page.ticket("web/get", """{"url":"${ADDRESS}fixtures?page=$it"}""")
            runCurrent()
        }
        repeat(55) {
            page.ticket(params = STEPS)
            runCurrent()
            page.later()
            phone.clock.advance(1_000)
        }
        val log = phone.log(app)
        assertEquals(3, log.count { it.what == Grant.WEB })
        assertEquals(50, log.count { it.what == "health.steps" })
        assertEquals(setOf(0, 1, 2).map { "${ADDRESS}fixtures?page=$it" }.toSet(), log.filter { it.what == Grant.WEB }.map { it.sent }.toSet())
    }

    // Answers that could break the platform

    @Test
    fun `an answer that is nested too deeply is refused before anything walks into it`() = runTest {
        val phone = Phone(backgroundScope)
        phone.broker.get = { Reply.Ok(nested(20_000)) }
        val app = phone.install(WEB)
        phone.allow(app, Grant.WEB)
        val page = phone.open(app)
        val deep = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertEquals("SERVICE_FAILED", page.answer(deep).reason)
        assertTrue(tooDeep(nested(Calls.MAX_DEPTH), Calls.MAX_DEPTH))
        assertTrue(!tooDeep(nested(Calls.MAX_DEPTH - 1), Calls.MAX_DEPTH))
        phone.broker.get = { Reply.Ok(nested(Calls.MAX_DEPTH - 1)) }
        val fits = page.ticket("web/get", FIXTURES)
        runCurrent()
        assertNotNull(page.answer(fits).data)
    }

    /** A number in [depth] lists, one inside the other. */
    private fun nested(depth: Int): JsonElement {
        var value: JsonElement = JsonPrimitive(1)
        repeat(depth) { value = JsonArray(listOf(value)) }
        return value
    }

    @Test
    fun `an error of the machine in one answer does not end the session`() = runTest {
        val phone = Phone(backgroundScope)
        val (_, page) = weatherApp(phone)
        phone.broker.call = { _, _, _ -> throw StackOverflowError() }
        val broken = page.ticket()
        runCurrent()
        assertEquals("SERVICE_FAILED", page.answer(broken).reason)
        phone.broker.call = { block, operation, _ -> phone.standIn(block, operation) }
        val next = page.ticket()
        runCurrent()
        assertNotNull(page.answer(next).data)
    }
}
