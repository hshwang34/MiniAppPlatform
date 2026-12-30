package dev.miniapp.platform.connections

import dev.miniapp.catalog.BlockKind
import dev.miniapp.core.Answer
import dev.miniapp.core.Manifest
import dev.miniapp.core.Outside
import dev.miniapp.core.PhoneRequest
import dev.miniapp.core.Question
import dev.miniapp.core.Reply
import dev.miniapp.core.ScreenBridge
import dev.miniapp.core.testing.FakePageLoad
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The location block without a phone: what an app gets of a position, from which source, and when Android is asked
 * for its permission.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocationBlockTest {
    /** Android's location service, as a test sets it. */
    private class Phone : PhoneLocation {
        override var switchedOn = true
        var has = setOf("fused", "network", "gps")
        var off = emptySet<String>()
        val fresh = mutableMapOf<String, Fix>()
        val last = mutableMapOf<String, Fix>()
        val asked = mutableListOf<String>()

        override fun sources() = has
        override fun isOn(source: String) = source in has && source !in off
        override suspend fun fresh(source: String, waitMillis: Long): Fix? {
            asked += source
            return fresh[source]
        }
        override fun last(source: String): Fix? {
            asked += "last $source"
            return last[source]
        }
    }

    private val now = Instant.parse("2026-07-16T12:00:00Z").toEpochMilli()
    private val phone = Phone()
    private var granted = true
    private val permission = LocationPermission({ granted })
    private val block = LocationBlock(phone, permission, { now })

    /** An exact spot, to twelve metres, found four seconds ago. */
    private val exact = Fix(52.520008, 13.404954, 12f, 4_000)

    private fun request(kept: String? = null, operation: String = "current") =
        PhoneRequest(operation, JsonObject(emptyMap()), choice = null, firstDay = null, kept = kept)

    /** As the gateway calls the block: first what the phone asks the person, then the answer. */
    private suspend fun call(kept: String? = null): Reply {
        block.prepare(request(kept))
        return block.answer(request(kept))
    }

    /**
     * A screen that shows Android's question whenever it is wanted. [answer] is what the person says each time, and
     * null leaves the question open.
     */
    private fun TestScope.screen(answer: () -> Boolean?): () -> Int {
        var shown = 0
        backgroundScope.launch {
            permission.asking.collect { wanted: CompletableDeferred<Boolean>? ->
                if (wanted != null) {
                    shown++
                    answer()?.let {
                        granted = it
                        permission.answered(it)
                    }
                }
            }
        }
        runCurrent()
        return { shown }
    }

    @Test
    fun `a position is rounded to two decimals, whatever Android gave, and says when it was found`() = runTest {
        phone.fresh["fused"] = exact
        val reply = call() as Reply.Ok
        assertEquals(
            Json.parseToJsonElement(
                """{"latitude":52.52,"longitude":13.4,"accuracyMeters":1000,"at":"2026-07-16T11:59:56Z"}""",
            ),
            reply.data,
        )
        // Nothing of the exact spot is left in any form.
        assertFalse("520008" in reply.data.toString() || "404954" in reply.data.toString())
        assertNull(everything.operation("location", "current")!!.problemWithAnswer(reply.data))
    }

    @Test
    fun `every position fits the catalog, also at the ends of the world and with values Android should not give`() {
        val odd = listOf(
            Fix(90.0, 180.0, 0f, 0),
            Fix(-90.0, -180.0, Float.NaN, 0),
            Fix(89.999, 179.999, 5_000_000f, 0),
            Fix(-0.004, 0.004, 2000.2f, -60_000),
            Fix(91.0, -181.0, Float.POSITIVE_INFINITY, Long.MAX_VALUE),
        )
        val operation = everything.operation("location", "current")!!
        for (fix in odd) {
            val data = LocationBlock.position(fix, now)
            assertNull("$fix: $data", operation.problemWithAnswer(data))
            for (name in listOf("latitude", "longitude")) {
                val value = data.getValue(name).jsonPrimitive.content.toBigDecimal().stripTrailingZeros()
                assertTrue("$name of $fix: $value", value.scale() <= 2)
            }
            // Never a time that is still to come.
            assertTrue(Instant.parse(data.getValue("at").jsonPrimitive.content).toEpochMilli() <= now)
        }
        assertEquals(JsonPrimitive(2001), LocationBlock.position(odd[3], now)["accuracyMeters"])
    }

    @Test
    fun `no position yet is an answer, and an old one that Android remembers is given only while it is young`() =
        runTest {
            assertEquals(Reply.Ok(LocationBlock.NONE), call())
            assertNull(everything.operation("location", "current")!!.problemWithAnswer(LocationBlock.NONE))
            // Its age is the phone's own count of time, so setting the clock makes nothing younger or older.
            phone.last["fused"] = exact.copy(ageMillis = 20 * 60_000)
            val old = call() as Reply.Ok
            assertEquals(JsonPrimitive("2026-07-16T11:40:00Z"), old.data.jsonObject["at"])
            phone.last["fused"] = exact.copy(ageMillis = LocationBlock.MAX_AGE_MILLIS + 1)
            assertEquals(Reply.Ok(LocationBlock.NONE), call())
        }

    @Test
    fun `an app keeps the source of its first position and is never given another while the phone has it`() = runTest {
        phone.off = setOf("fused")
        phone.fresh["network"] = exact
        phone.fresh["gps"] = exact.copy(latitude = 52.53)
        val first = call() as Reply.Ok
        assertEquals("network", first.keep)
        // Later the combined source is on again, and the app's own is off. That is the phone's setting, which the
        // person can change. The app gets neither another source's position nor "no position yet".
        phone.off = setOf("network")
        phone.fresh["fused"] = exact
        phone.asked.clear()
        assertEquals(Reply.SettingOff, call(kept = "network"))
        assertEquals(emptyList<String>(), phone.asked)
        phone.off = emptySet()
        assertEquals("network", (call(kept = "network") as Reply.Ok).keep)
        assertEquals(listOf("network"), phone.asked)
    }

    @Test
    fun `when the phone no longer has the kept source, one other takes its place, always the same`() = runTest {
        phone.has = setOf("network", "gps")
        phone.fresh["network"] = exact
        phone.fresh["gps"] = exact.copy(latitude = 52.53)
        // Kept from before an update of the phone, or something that never was a source.
        for (gone in listOf("fused", "passive")) {
            phone.asked.clear()
            assertTrue(call(kept = gone) is Reply.Ok)
            assertEquals(listOf("network"), phone.asked)
        }
        // Also when that one is off: then it is the phone's setting, and still not the third source.
        phone.off = setOf("network")
        phone.asked.clear()
        assertEquals(Reply.SettingOff, call(kept = "fused"))
        assertEquals(emptyList<String>(), phone.asked)
    }

    @Test
    fun `without a position no source is kept, so the next call may try the first that is on`() = runTest {
        val none = call() as Reply.Ok
        assertNull(none.keep)
        assertEquals(listOf("fused", "last fused"), phone.asked)
    }

    @Test
    fun `Android is asked only when a call comes, and a no is the phone's setting`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        val shown = screen { false }
        assertEquals(0, shown())
        assertEquals(Reply.SettingOff, call())
        assertEquals(1, shown())
        assertNull(permission.asking.value)
        assertEquals(emptyList<String>(), phone.asked)
    }

    @Test
    fun `one no, a question swiped away or a permission that ran out never turns location off for good`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        val answers = ArrayDeque(listOf(false, false, true))
        val shown = screen { answers.removeFirst() }
        // Android is asked again each time the permission is missing. It decides itself when to stop showing its question.
        assertEquals(Reply.SettingOff, call())
        assertEquals(Reply.SettingOff, call())
        assertTrue(call() is Reply.Ok)
        assertEquals(3, shown())
        // "Only this time" has run out, or Android took an unused permission back.
        granted = false
        answers += true
        assertTrue(call() is Reply.Ok)
        assertEquals(4, shown())
        // While it is given, nobody is asked.
        assertTrue(call() is Reply.Ok)
        assertEquals(4, shown())
    }

    @Test
    fun `a question that nobody answers is taken away after its time, and the next call asks again`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        var answer: Boolean? = null
        val shown = screen { answer }
        assertEquals(Reply.SettingOff, call())
        assertEquals(LocationPermission.WAIT_MILLIS, testScheduler.currentTime)
        assertNull(permission.asking.value)
        answer = true
        assertTrue(call() is Reply.Ok)
        assertEquals(2, shown())
    }

    @Test
    fun `calls that come while the person decides wait for the same answer, and a late yes counts`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        val shown = screen { null }
        val first = async { call() }
        val second = async { call() }
        runCurrent()
        assertEquals(1, shown())
        assertFalse(first.isCompleted || second.isCompleted)
        // The person takes half a minute, far longer than a call may take.
        advanceTimeBy(30_000)
        runCurrent()
        assertFalse(first.isCompleted || second.isCompleted)
        granted = true
        permission.answered(true)
        assertTrue(first.await() is Reply.Ok)
        assertTrue(second.await() is Reply.Ok)
        assertEquals(1, shown())
    }

    @Test
    fun `a caller that is cancelled leaves the question for the others`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        val shown = screen { null }
        val first = async { call() }
        val second = async { call() }
        runCurrent()
        first.cancel()
        runCurrent()
        granted = true
        permission.answered(true)
        assertTrue(second.await() is Reply.Ok)
        assertEquals(1, shown())
        assertNull(permission.asking.value)
    }

    @Test
    fun `the answer itself never asks, so nothing is read on a yes that Android did not give`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        val shown = screen { true }
        assertEquals(Reply.SettingOff, block.answer(request()))
        assertEquals(0, shown())
        assertEquals(emptyList<String>(), phone.asked)
    }

    @Test
    fun `with no screen to ask on, nothing is asked and nothing is read`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        assertEquals(Reply.SettingOff, call())
        assertNull(permission.asking.value)
        assertEquals(emptyList<String>(), phone.asked)
    }

    @Test
    fun `Android's switch off, every source off, or no source at all`() = runTest {
        phone.fresh["fused"] = exact
        phone.switchedOn = false
        assertEquals(Reply.SettingOff, call())
        phone.switchedOn = true
        phone.off = phone.has
        assertEquals(Reply.SettingOff, call())
        phone.has = emptySet()
        assertEquals(Reply.Unsupported, call())
        phone.has = setOf("passive")
        assertEquals(Reply.Unsupported, call())
        assertEquals(emptyList<String>(), phone.asked)
    }

    @Test
    fun `an operation it doesn't know is not answered`() = runTest {
        phone.fresh["fused"] = exact
        assertEquals(Reply.Unsupported, block.answer(request(operation = "watch")))
        assertEquals(emptyList<String>(), phone.asked)
    }

    // Through the gateway

    private val where =
        """{"capability":"block","name":"location","operations":["current"],"reason":"Finds the forecast for where you are."}"""
    private val call = """{"block":"location","operation":"current","params":{}}"""

    @Test
    fun `the platform's question comes first, then Android's, then a rounded position, the private mark and the kept source`() =
        runTest {
            val test = TestPhone(backgroundScope, more = mapOf(LOCATION to block))
            phone.fresh["fused"] = exact
            granted = false
            val shown = screen { true }
            val app = test.install(where, WEATHER, name = "Run planner")
            val load = FakePageLoad()
            assertTrue("ticket" in test.send(app, "blocks/call", call, load).getValue("result").jsonObject)
            runCurrent()
            // Only the platform's own question so far. Android was not asked, and nothing was read.
            val question = test.asker.asked.single() as Question.UseBlock
            assertEquals(0, shown())
            assertEquals(emptyList<String>(), phone.asked)
            val words = words(question, everything)
            assertEquals("Let Run planner use your location?", words.title)
            assertEquals(
                listOf(
                    "It reads roughly where you are: your area, not your exact spot. Only while the app is open.",
                    "This app also uses Weather (Open-Meteo). What it reads can be sent there.",
                ),
                words.lines,
            )
            assertEquals("Finds the forecast for where you are.", words.reason)
            assertTrue(words.ticks.isEmpty())

            test.asker.answer(Answer(allowed = true))
            runCurrent()
            assertEquals(1, shown())
            val late = Json.parseToJsonElement(load.posted.single()).jsonObject.getValue("params").jsonObject
            assertEquals(
                Json.parseToJsonElement(
                    """{"latitude":52.52,"longitude":13.4,"accuracyMeters":1000,"at":"2026-07-16T11:59:56Z"}""",
                ),
                late.getValue("result").jsonObject.getValue("data"),
            )
            test.store.read { tx ->
                assertEquals(setOf("location.current"), tx.facts(app.appId).privateKinds)
                assertEquals("fused", tx.grant(app.appId, LOCATION)!!.kept)
            }
            // The next call gets that source back, and no other is tried.
            phone.asked.clear()
            test.send(app, "blocks/call", call, FakePageLoad())
            runCurrent()
            assertEquals(listOf("fused"), phone.asked)
            // The weather service is a question of its own.
            test.send(app, "blocks/call", FORECAST, FakePageLoad())
            runCurrent()
            assertEquals("Let Run planner use Weather?", words(test.asker.asked.last(), everything).title)
        }

    @Test
    fun `after not now to the platform's question, Android is never asked and nothing is read`() = runTest {
        val test = TestPhone(backgroundScope, more = mapOf(LOCATION to block))
        phone.fresh["fused"] = exact
        granted = false
        val shown = screen { true }
        val app = test.install(where)
        val load = FakePageLoad()
        test.send(app, "blocks/call", call, load)
        runCurrent()
        assertEquals(
            listOf("This app has no way to send it anywhere."),
            words(test.asker.asked.single(), everything).lines.drop(1),
        )
        test.asker.answer(Answer.NOT_NOW)
        runCurrent()
        assertTrue(load.posted.single(), "ACCESS_OFF" in load.posted.single())
        assertEquals(0, shown())
        assertEquals(emptyList<String>(), phone.asked)
        test.store.read { tx -> assertEquals(emptySet<String>(), tx.facts(app.appId).privateKinds) }
    }

    @Test
    fun `Android's question may take longer than a call, and the position still comes`() = runTest {
        val test = TestPhone(backgroundScope, more = mapOf(LOCATION to block))
        phone.fresh["fused"] = exact
        granted = false
        val shown = screen { null }
        val app = test.install(where)
        val load = FakePageLoad()
        test.send(app, "blocks/call", call, load)
        runCurrent()
        test.asker.answer(Answer(allowed = true))
        advanceTimeBy(40_000)
        runCurrent()
        assertEquals(1, shown())
        assertEquals(emptyList<String>(), load.posted)
        granted = true
        permission.answered(true)
        runCurrent()
        assertTrue(load.posted.single(), "\"latitude\":52.52" in load.posted.single())
    }

    @Test
    fun `an update that adds Weather to an app that reads the position says so, on the sheet and in the question`() =
        runTest {
            val test = TestPhone(backgroundScope, more = mapOf(LOCATION to block))
            phone.fresh["fused"] = exact
            val app = test.install(where, name = "Run planner")
            test.send(app, "blocks/call", call, FakePageLoad())
            runCurrent()
            // Asked when the app had no service: "no way to send it anywhere".
            assertEquals(
                "This app has no way to send it anywhere.",
                words(test.asker.asked.single(), everything).lines.last(),
            )
            test.asker.answer(Answer(allowed = true))
            runCurrent()

            val before = Manifest.parse(manifestText(where, name = "Run planner"), everything)
            val now = Manifest.parse(manifestText(where, WEATHER, name = "Run planner", version = 2), everything)
            val kept =
                test.store.read { tx ->
                    Kept.of(before, tx.grants(app.appId), everything, tx.facts(app.appId).privateKinds)
                }
            assertEquals(
                listOf(
                    "Your location, which you allowed. The app says: Finds the forecast for where you are.",
                    "Weather (Open-Meteo). New in this update, so it asks you first. " +
                        "This app also reads your location. " +
                        "It can be sent there. The app says: Shows the weather.",
                ),
                usesLines(now, everything, kept),
            )

            val updated =
                test.gateway.install(
                    test.pack(where, WEATHER, name = "Run planner", version = 2),
                    dev.miniapp.core.Arrival.MADE_HERE,
                )
            test.send(updated, "blocks/call", FORECAST, FakePageLoad())
            runCurrent()
            val asked = words(test.asker.asked.last(), everything)
            assertEquals("Let Run planner use Weather?", asked.title)
            assertEquals("This app also reads your location. It can be sent there.", asked.lines.last())
            // And the switch on the access screen asks with the same words.
            test.asker.answer(Answer.NOT_NOW)
            runCurrent()
            val switch = test.gateway.switchQuestion(updated.appId, "weather")
            assertEquals(asked, words(switch!!, everything))
        }

    @Test
    fun `the access screen leads to the phone's settings when Android gives no position, and removal says what stays`() {
        val uses = Manifest.parse(manifestText(where), everything)
        val other = Manifest.parse(manifestText(WEATHER), everything)
        assertEquals(
            "Location is off for MiniApps in the phone's settings, so no app gets a position.",
            locationSettingLine(uses, everything, grantedByAndroid = false),
        )
        assertNull(locationSettingLine(uses, everything, grantedByAndroid = true))
        assertNull(locationSettingLine(other, everything, grantedByAndroid = false))
        // A catalog that holds location back says nothing about it.
        val without = dev.miniapp.catalog.Catalog.parse(
            java.io.File("../schema/catalog.json").readText().replace(
                Regex(""""name": "location"[\s\S]*?"released": true"""),
            ) { it.value.replace(""""released": true""", """"released": false""") },
        )
        assertNull(without.block(LOCATION))
        assertNull(locationSettingLine(other, without, grantedByAndroid = false))

        val left =
            "No other app uses your location. You can take the permission back from MiniApps in the phone's settings."
        assertEquals(left, locationLeftover(uses, listOf(other, null), everything, grantedByAndroid = true))
        assertNull(locationLeftover(uses, listOf(other, uses), everything, grantedByAndroid = true))
        assertNull(locationLeftover(other, listOf(other), everything, grantedByAndroid = true))
        assertNull(locationLeftover(uses, emptyList(), everything, grantedByAndroid = false))
        assertNull(locationLeftover(null, emptyList(), everything, grantedByAndroid = true))
        assertNull(locationLeftover(other, emptyList(), without, grantedByAndroid = true))
    }

    @Test
    fun `the install question, the access screen's switch and the log say what the block is`() {
        val manifest = Manifest.parse(manifestText(RECORDS, where, WEATHER), everything)
        assertEquals(
            listOf(
                "Its own saved data. The app says: Keeps your notes.",
                "Your location, if you allow it. The app says: Finds the forecast for where you are.",
                "Weather (Open-Meteo). The app says: Shows the weather.",
            ),
            usesLines(manifest, everything),
        )
        val location = everything.block(LOCATION)!!
        assertEquals("Location", location.named())
        assertEquals(
            listOf("It reads roughly where you are: your area, not your exact spot. Only while the app is open."),
            location.says(listOf("current")),
        )
        assertEquals(
            "Read your position",
            dev.miniapp.core.LoggedRequest("1", "a", 0, "location.current", null, dev.miniapp.core.Outcome.OK).what(
                everything,
            ),
        )
        assertEquals("position", kindWords("location.current", everything))
        // The catalog that ships has it too.
        assertEquals(usesLines(manifest, everything), usesLines(manifest, dev.miniapp.catalog.Catalog.standard))
    }

    @Test
    fun `the catalog's block is a private phone block with one operation, and it is released`() {
        val location = everything.block(LOCATION)!!
        assertEquals(BlockKind.PHONE, location.kind)
        assertTrue(location.isPrivate)
        assertEquals(listOf("current"), location.operations.map { it.name })
        assertFalse(location.operations.single().live)
        assertEquals(location, dev.miniapp.catalog.Catalog.standard.block(LOCATION))
        assertTrue(Manifest.parse(manifestText(where), everything).isPrivate(everything))
    }
}
