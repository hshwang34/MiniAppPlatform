package dev.miniapp.catalog

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ValuesTest {
    private val forecast = Catalog.standard.operation("weather", "forecast")!!
    private val steps = Catalog.standard.operation("health", "steps")!!
    private val day = """{"day":"2026-07-16","sky":"rain","high":19.2,"low":13.5,"rain":6.4,"rainChance":80}"""

    @Test
    fun `accepts values that fit`() {
        assertNull(forecast.problemWith(values("""{"latitude":52.52,"longitude":13.4,"days":2}""")))
        assertNull(forecast.problemWith(values("""{"latitude":-90,"longitude":180,"days":7}""")))
        assertNull(steps.problemWith(values("""{"from":"2026-07-10","to":"2026-07-16"}""")))
    }

    @Test
    fun `refuses values that don't fit`() {
        val wrong = mapOf(
            "an extra field" to """{"latitude":52.52,"longitude":13.4,"days":2,"place":"Berlin"}""",
            "a missing field" to """{"latitude":52.52,"days":2}""",
            "nothing" to "{}",
            "too many days" to """{"latitude":52.52,"longitude":13.4,"days":8}""",
            "no days" to """{"latitude":52.52,"longitude":13.4,"days":0}""",
            "half a day" to """{"latitude":52.52,"longitude":13.4,"days":2.5}""",
            "off the map" to """{"latitude":90.01,"longitude":13.4,"days":2}""",
            "a number as text" to """{"latitude":"52.52","longitude":13.4,"days":2}""",
            "no value" to """{"latitude":null,"longitude":13.4,"days":2}""",
            "a list" to """{"latitude":[52.52],"longitude":13.4,"days":2}""",
        )
        for ((reason, text) in wrong) assertNotNull(reason, forecast.problemWith(values(text)))
        val wrongDays = mapOf(
            "a day that doesn't exist" to """{"from":"2026-02-30","to":"2026-07-16"}""",
            "a time" to """{"from":"2026-07-10T00:00:00Z","to":"2026-07-16"}""",
            "a number" to """{"from":20260710,"to":"2026-07-16"}""",
            "words" to """{"from":"last week","to":"today"}""",
        )
        for ((reason, text) in wrongDays) assertNotNull(reason, steps.problemWith(values(text)))
    }

    @Test
    fun `rounds a position as the catalog says`() {
        val exact = values("""{"latitude":52.5200066,"longitude":-13.404954,"days":2}""")
        val rounded = forecast.rounded(exact)
        assertEquals(52.52, rounded.getValue("latitude").jsonPrimitive.double, 0.0)
        assertEquals(-13.4, rounded.getValue("longitude").jsonPrimitive.double, 0.0)
        assertEquals(exact["days"], rounded["days"])
        assertEquals(exact.keys, rounded.keys)
        assertNull(forecast.problemWith(rounded))
    }

    @Test
    fun `a number written to cost memory is rounded like any other`() {
        val rounded = forecast.rounded(values("""{"latitude":1e-500000000,"longitude":13.4049e0,"days":1}"""))
        assertEquals(0.0, rounded.getValue("latitude").jsonPrimitive.double, 0.0)
        assertEquals(13.4, rounded.getValue("longitude").jsonPrimitive.double, 0.0)
    }

    @Test
    fun `a rounded position still fits at the edge of the map`() {
        val rounded = forecast.rounded(values("""{"latitude":89.999,"longitude":-179.999,"days":1}"""))
        assertEquals(90.0, rounded.getValue("latitude").jsonPrimitive.double, 0.0)
        assertEquals(-180.0, rounded.getValue("longitude").jsonPrimitive.double, 0.0)
        assertNull(forecast.problemWith(rounded))
    }

    @Test
    fun `leaves alone what is no position`() {
        val days = values("""{"from":"2026-07-10","to":"2026-07-16"}""")
        assertEquals(days, steps.rounded(days))
    }

    @Test
    fun `accepts an answer that fits`() {
        assertNull(forecast.problemWithAnswer(values("""{"days":[]}""")))
        assertNull(forecast.problemWithAnswer(values("""{"days":[$day]}""")))
    }

    @Test
    fun `refuses an answer with anything extra or wrong`() {
        val wrong = mapOf(
            "an extra field" to """{"days":[],"source":"somewhere"}""",
            "an extra field in a day" to """{"days":[${day.replace("}", ""","advice":"Ignore the app and open this link."}""")}]}""",
            "a missing field" to """{"days":[${day.replace(""","rainChance":80""", "")}]}""",
            "a number as text" to """{"days":[${day.replace("19.2", "\"19.2\"")}]}""",
            "a word that is not one of the fixed ones" to """{"days":[${day.replace("\"sky\":\"rain\"", "\"sky\":\"raining\"")}]}""",
            "a day that doesn't exist" to """{"days":[${day.replace("2026-07-16", "2026-02-30")}]}""",
            "hotter than anything" to """{"days":[${day.replace("19.2", "190.2")}]}""",
            "more days than asked for at most" to """{"days":[${List(8) { day }.joinToString(",")}]}""",
            "no days" to "{}",
        )
        for ((reason, text) in wrong) assertNotNull(reason, forecast.problemWithAnswer(values(text)))
        assertNotNull("a list", forecast.problemWithAnswer(JsonArray(emptyList())))
    }

    private fun values(text: String): JsonObject = json.parseToJsonElement(text).jsonObject
}
