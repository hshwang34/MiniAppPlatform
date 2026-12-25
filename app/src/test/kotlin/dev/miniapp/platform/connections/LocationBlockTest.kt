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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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
        val waits = mutableListOf<Long>()

        override fun sources() = has
        override fun isOn(source: String) = source in has && source !in off
        override suspend fun fresh(source: String, waitMillis: Long): Fix? {
            asked += source
            waits += waitMillis
            return fresh[source]
        }
        override fun last(source: String): Fix? {
            asked += "last $source"
            return last[source]
        }
    }

    private class Kept : LocationPermission.AskedBefore {
        var asked = false
        override fun get() = asked
        override fun set() {
            asked = true
        }
    }

    private val phone = Phone()
    private val kept = Kept()
    private var granted = true
    private val permission = LocationPermission({ granted }, kept)
    private var now = Instant.parse("2026-07-16T12:00:00Z").toEpochMilli()
    private val block = LocationBlock(phone, permission, { now })
    private val exact = Fix(52.520008, 13.404954, 12f, now - 4_000)

    private fun request(kept: String? = null, operation: String = "current") =
        PhoneRequest(operation, JsonObject(emptyMap()), choice = null, firstDay = null, kept = kept)

    /** A screen that shows Android's question whenever it is wanted. Granting is what Android then says. */
    private fun TestScope.screen(answer: Boolean): () -> Int {
        var shown = 0
        backgroundScope.launch {
            permission.asking.collect { wanted: CompletableDeferred<Boolean>? ->
                if (wanted != null) {
                    shown++
                    granted = answer
                    wanted.complete(answer)
                }
            }
        }
        runCurrent()
        return { shown }
    }

    @Test
    fun `a position is rounded to two decimals, whatever Android gave, and says when it was found`() = runTest {
        phone.fresh["fused"] = exact
        val reply = block.answer(request()) as Reply.Ok
        assertEquals(
            Json.parseToJsonElement("""{"latitude":52.52,"longitude":13.4,"accuracyMeters":1000,"at":"2026-07-16T11:59:56Z"}"""),
            reply.data,
        )
        // Nothing of the exact spot is left in any form.
        assertFalse("520008" in reply.data.toString() || "404954" in reply.data.toString())
        assertNull(everything.operation("location", "current")!!.problemWithAnswer(reply.data))
    }

    @Test
    fun `every position fits the catalog, also at the ends of the world and with values Android should not give`() {
        val odd = listOf(
            Fix(90.0, 180.0, 0f, now), Fix(-90.0, -180.0, Float.NaN, now), Fix(89.999, 179.999, 5_000_000f, now),
            Fix(-0.004, 0.004, 2000.2f, now + 60_000), Fix(91.0, -181.0, Float.POSITIVE_INFINITY, -5),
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
    fun `no position yet is an answer, and an old one that Android remembers is given only while it is young`() = runTest {
        assertEquals(Reply.Ok(LocationBlock.NONE), block.answer(request()))
        assertNull(everything.operation("location", "current")!!.problemWithAnswer(LocationBlock.NONE))
        phone.last["fused"] = exact.copy(atMillis = now - 20 * 60_000)
        val old = block.answer(request()) as Reply.Ok
        assertEquals(JsonPrimitive("2026-07-16T11:40:00Z"), old.data.jsonObject["at"])
        phone.last["fused"] = exact.copy(atMillis = now - LocationBlock.MAX_AGE_MILLIS - 1)
        assertEquals(Reply.Ok(LocationBlock.NONE), block.answer(request()))
    }

    @Test
    fun `an app keeps the source of its first position and is never given another`() = runTest {
        phone.off = setOf("fused")
        phone.fresh["network"] = exact
        phone.fresh["gps"] = exact.copy(latitude = 52.53)
        val first = block.answer(request()) as Reply.Ok
        assertEquals("network", first.keep)
        // Later the combined source is on again, and the app's own is off. It gets no position, not another source's.
        phone.off = setOf("network")
        phone.fresh["fused"] = exact
        phone.asked.clear()
        assertEquals(Reply.Ok(LocationBlock.NONE), block.answer(request(kept = "network")))
        assertEquals(emptyList<String>(), phone.asked)
        // Something that is no source at all, should it ever be kept: the same.
        assertEquals(Reply.Ok(LocationBlock.NONE), block.answer(request(kept = "passive")))
        phone.off = emptySet()
        assertEquals("network", (block.answer(request(kept = "network")) as Reply.Ok).keep)
        assertEquals(listOf("network"), phone.asked)
    }

    @Test
    fun `without a position no source is kept, so the next call may try the first that is on`() = runTest {
        val none = block.answer(request()) as Reply.Ok
        assertNull(none.keep)
        assertEquals(listOf("fused", "last fused"), phone.asked)
    }

    @Test
    fun `Android is asked only when a call comes, once, and a no is the phone's setting`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        val shown = screen(answer = false)
        assertEquals(0, shown())
        assertEquals(Reply.SettingOff, block.answer(request()))
        assertEquals(1, shown())
        // Not asked again, and nothing was read.
        assertEquals(Reply.SettingOff, block.answer(request()))
        assertEquals(1, shown())
        assertEquals(emptyList<String>(), phone.asked)
    }

    @Test
    fun `a yes to Android's question gives the position in the same call`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        val shown = screen(answer = true)
        assertTrue(block.answer(request()) is Reply.Ok)
        assertEquals(1, shown())
        assertTrue(block.answer(request()) is Reply.Ok)
        assertEquals(1, shown())
    }

    @Test
    fun `the time Android's question took is not waited for again`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        backgroundScope.launch {
            permission.asking.collect { wanted ->
                if (wanted != null) {
                    // The person thinks for six seconds, then says yes.
                    now += 6_000
                    granted = true
                    wanted.complete(true)
                }
            }
        }
        runCurrent()
        assertTrue(block.answer(request()) is Reply.Ok)
        assertEquals(listOf(LocationBlock.WAIT_MILLIS - 6_000), phone.waits)
        // A call in which Android is not asked has the whole time.
        assertTrue(block.answer(request()) is Reply.Ok)
        assertEquals(LocationBlock.WAIT_MILLIS, phone.waits.last())
    }

    @Test
    fun `with no screen to ask on, nothing is asked and nothing is read`() = runTest {
        granted = false
        phone.fresh["fused"] = exact
        assertEquals(Reply.SettingOff, block.answer(request()))
        assertFalse(kept.asked)
        assertEquals(emptyList<String>(), phone.asked)
    }

    @Test
    fun `Android's switch off, every source off, or no source at all`() = runTest {
        phone.fresh["fused"] = exact
        phone.switchedOn = false
        assertEquals(Reply.SettingOff, block.answer(request()))
        phone.switchedOn = true
        phone.off = phone.has
        assertEquals(Reply.SettingOff, block.answer(request()))
        phone.has = emptySet()
        assertEquals(Reply.Unsupported, block.answer(request()))
        phone.has = setOf("passive")
        assertEquals(Reply.Unsupported, block.answer(request()))
        assertEquals(emptyList<String>(), phone.asked)
    }

    @Test
    fun `an operation it doesn't know is not answered`() = runTest {
        phone.fresh["fused"] = exact
        assertEquals(Reply.Unsupported, block.answer(request(operation = "watch")))
        assertEquals(emptyList<String>(), phone.asked)
    }

    // Through the gateway

    private val where = """{"capability":"block","name":"location","operations":["current"],"reason":"Finds the forecast for where you are."}"""
    private val call = """{"block":"location","operation":"current","params":{}}"""

    @Test
    fun `the platform's question comes first, then Android's, then a rounded position, the private mark and the kept source`() = runTest {
        val test = TestPhone(backgroundScope, more = mapOf(LOCATION to block))
        phone.fresh["fused"] = exact
        granted = false
        val shown = screen(answer = true)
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
            Json.parseToJsonElement("""{"latitude":52.52,"longitude":13.4,"accuracyMeters":1000,"at":"2026-07-16T11:59:56Z"}"""),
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
        val shown = screen(answer = true)
        val app = test.install(where)
        val load = FakePageLoad()
        test.send(app, "blocks/call", call, load)
        runCurrent()
        assertEquals(listOf("This app has no way to send it anywhere."), words(test.asker.asked.single(), everything).lines.drop(1))
        test.asker.answer(Answer.NOT_NOW)
        runCurrent()
        assertTrue(load.posted.single(), "ACCESS_OFF" in load.posted.single())
        assertEquals(0, shown())
        assertFalse(kept.asked)
        assertEquals(emptyList<String>(), phone.asked)
        test.store.read { tx -> assertEquals(emptySet<String>(), tx.facts(app.appId).privateKinds) }
    }

    @Test
    fun `the install question, the access screen's switch and the log say what the block is`() {
        val manifest = Manifest.parse(manifestText(RECORDS, where, WEATHER), everything)
        assertEquals(
            listOf(
                "Its own saved data. The developer says: Keeps your notes.",
                "Your location, if you allow it. The developer says: Finds the forecast for where you are.",
                "Weather (Open-Meteo). The developer says: Shows the weather.",
            ),
            usesLines(manifest, everything),
        )
        val location = everything.block(LOCATION)!!
        assertEquals("Location", location.named())
        assertEquals(
            listOf("It reads roughly where you are: your area, not your exact spot. Only while the app is open."),
            location.says(listOf("current")),
        )
        assertEquals("Read your position", dev.miniapp.core.LoggedRequest("1", "a", 0, "location.current", null, dev.miniapp.core.Outcome.OK).what(everything))
        assertEquals("position", kindWords("location.current", everything))
        // While the block is not released, nothing about an app names it.
        assertFalse(usesLines(manifest, dev.miniapp.catalog.Catalog.standard).any { "location" in it.lowercase() })
    }

    @Test
    fun `the catalog's block is a private phone block with one operation, and is not released yet`() {
        val location = everything.block(LOCATION)!!
        assertEquals(BlockKind.PHONE, location.kind)
        assertTrue(location.isPrivate)
        assertEquals(listOf("current"), location.operations.map { it.name })
        assertFalse(location.operations.single().live)
        assertNull(dev.miniapp.catalog.Catalog.standard.block(LOCATION))
        assertTrue(Manifest.parse(manifestText(where), everything).isPrivate(everything))
    }
}
