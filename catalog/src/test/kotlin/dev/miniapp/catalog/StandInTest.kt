package dev.miniapp.catalog

import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StandInTest {
    private val clock = at("2026-07-16T10:00:00Z")
    private val operations = everything.blocks.flatMap { block -> block.operations.map { block to it } }

    @Test
    fun `every operation has a stand-in with the six cases`() {
        for ((block, operation) in operations) {
            val standIn = StandIn.of(block.name, operation.name)
            assertNotNull("${block.name}.${operation.name}", standIn)
            assertEquals(block.name, standIn!!.block)
            assertEquals(operation.name, standIn.operation)
            assertTrue("${block.name}.${operation.name}", standIn.caseNames.containsAll(StandIn.EVERY))
        }
    }

    @Test
    fun `there is no stand-in without an operation`() {
        val wanted = operations.map { (block, operation) -> "${block.name}.${operation.name}.json" }.toSet()
        assertEquals(wanted, File("../schema/stand-ins").list()!!.filterNot { it.startsWith(".") }.toSet())
    }

    @Test
    fun `every answer fits what the catalog says the operation returns`() {
        val problems = operations.flatMap { (block, operation) ->
            val standIn = StandIn.of(block.name, operation.name)!!
            standIn.caseNames.mapNotNull { name ->
                val data = standIn.case(name, clock)!!.data ?: return@mapNotNull null
                operation.problemWithAnswer(data)?.let { "${block.name}.${operation.name} $name: $it" }
            }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun `ok and hostile hold something, and empty holds nothing`() {
        for ((block, operation) in operations) {
            val standIn = StandIn.of(block.name, operation.name)!!
            fun lists(case: String) = standIn.case(case, clock)!!.data!!.values.filterIsInstance<JsonArray>()
            val place = "${block.name}.${operation.name}"
            // An answer is lists, or plain values that are all left out when there is nothing, such as no position.
            assertTrue(place, standIn.case(StandIn.OK, clock)!!.data!!.isNotEmpty())
            assertTrue(place, standIn.case(StandIn.EMPTY, clock)!!.data!!.values.all { it is JsonArray })
            assertTrue(place, lists(StandIn.OK).all { it.isNotEmpty() })
            assertTrue(place, lists(StandIn.HOSTILE).all { it.isNotEmpty() })
            assertTrue(place, lists(StandIn.EMPTY).all { it.isEmpty() })
            assertFalse(place, standIn.case(StandIn.OK, clock)!!.data == standIn.case(StandIn.HOSTILE, clock)!!.data)
        }
    }

    @Test
    fun `the other cases say why there is no answer`() {
        for ((block, operation) in operations) {
            val standIn = StandIn.of(block.name, operation.name)!!
            val place = "${block.name}.${operation.name}"
            val limited = standIn.case(StandIn.LIMITED, clock)!!
            assertEquals(place, "LIMIT_REACHED", limited.refusal)
            assertNotNull(place, limited.retryAfterSeconds)
            val offline = standIn.case(StandIn.OFFLINE, clock)!!
            val failed = standIn.case(StandIn.FAILED, clock)!!
            if (block.kind == BlockKind.SERVICE) {
                assertEquals(place, "OFFLINE", offline.refusal)
                assertEquals(place, "SERVICE_FAILED", failed.refusal)
            } else {
                // The phone needs no network.
                assertEquals(place, standIn.case(StandIn.OK, clock), offline)
                assertEquals(place, "PHONE_SETTING_OFF", failed.refusal)
                assertEquals(place, "PHONE_UNSUPPORTED", standIn.case("unsupported", clock)!!.refusal)
            }
        }
    }

    @Test
    fun `days are counted from the clock`() {
        val steps = StandIn.of("health", "steps")!!.case(StandIn.OK, clock)!!.data!!.getValue("days").jsonArray
        assertEquals("2026-07-10", steps.first().jsonObject.getValue("day").jsonPrimitive.content)
        assertEquals("2026-07-16", steps.last().jsonObject.getValue("day").jsonPrimitive.content)
        val tomorrow =
            StandIn.of("weather", "forecast")!!.case(StandIn.OK, clock)!!.data!!
                .getValue("days").jsonArray[1].jsonObject
        assertEquals("2026-07-17", tomorrow.getValue("day").jsonPrimitive.content)
        assertTrue(tomorrow.getValue("sunrise").jsonPrimitive.content.startsWith("2026-07-17T05:"))
    }

    @Test
    fun `the day is the one where the phone is, and months end where they end`() {
        val late = Clock.fixed(Instant.parse("2026-07-16T23:30:00Z"), ZoneOffset.ofHours(2))
        val steps = StandIn.of("health", "steps")!!
        assertEquals(
            "2026-07-17",
            steps.case(StandIn.OK, late)!!.data!!.getValue("days").jsonArray.last().jsonObject
                .getValue("day").jsonPrimitive.content,
        )
        val march = steps.case(StandIn.OK, at("2028-03-01T10:00:00Z"))!!.data!!.getValue("days").jsonArray
        assertEquals("2028-02-29", march[march.size - 2].jsonObject.getValue("day").jsonPrimitive.content)
    }

    @Test
    fun `no day is left as it was written`() {
        for ((block, operation) in operations) {
            val standIn = StandIn.of(block.name, operation.name)!!
            for (name in standIn.caseNames) assertFalse(
                "${block.name}.${operation.name} $name",
                standIn.case(name, clock).toString().contains("\$today"),
            )
        }
    }

    @Test
    fun `there is nothing for what the catalog doesn't have`() {
        assertNull(StandIn.of("weather", "tomorrow"))
        assertNull(StandIn.of("contacts", "pick"))
        assertNull(StandIn.of("weather", "forecast")!!.case("sunny", clock))
    }

    @Test
    fun `refuses a file that is not of the form`() {
        val good = """{"ok":{"data":{}},"empty":{"data":{}},"offline":{"refusal":"OFFLINE"},""" +
            """"limited":{"refusal":"LIMIT_REACHED","retryAfterSeconds":60},"failed":{"refusal":"SERVICE_FAILED"},"hostile":{"data":{}}}"""
        fun file(cases: String) = """{"block":"weather","operation":"forecast","cases":$cases}"""
        assertEquals(StandIn.EVERY.toSet(), StandIn.parse(file(good)).caseNames)
        val wrong = mapOf(
            "not JSON" to "hello",
            "no cases" to """{"block":"weather","operation":"forecast"}""",
            "a case is missing" to file(good.replace(""""empty":{"data":{}},""", "")),
            "an answer and a refusal at once" to file(
                good.replace("""{"refusal":"OFFLINE"}""", """{"refusal":"OFFLINE","data":{}}"""),
            ),
            "neither an answer nor a refusal" to file(good.replace("""{"refusal":"OFFLINE"}""", "{}")),
            "ok without an answer" to file(good.replace(""""ok":{"data":{}}""", """"ok":{"refusal":"OFFLINE"}""")),
            "a reason of its own" to file(good.replace("SERVICE_FAILED", "TRY_AGAIN")),
            "a limit without a time to wait" to file(good.replace(""","retryAfterSeconds":60""", "")),
            "a time to wait without a limit" to file(
                good.replace("""{"refusal":"OFFLINE"}""", """{"refusal":"OFFLINE","retryAfterSeconds":60}"""),
            ),
            "an unknown field" to file(good).replace("""{"block"""", """{"url":"x","block""""),
        )
        for ((reason, text) in wrong) assertThrows(reason, IllegalArgumentException::class.java) { StandIn.parse(text) }
    }

    private fun at(moment: String) = Clock.fixed(Instant.parse(moment), ZoneOffset.UTC)
}
