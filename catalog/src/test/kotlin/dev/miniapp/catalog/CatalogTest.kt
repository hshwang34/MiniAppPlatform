package dev.miniapp.catalog

import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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

/** Every block released and own addresses on, for the rules of what is not released yet. */
internal val everything = Catalog.standard.withEverythingReleased()

class CatalogTest {
    private val file = File("../schema/catalog.json").readText()
    private val root = json.parseToJsonElement(file).jsonObject

    @Test
    fun `the catalog that is packed is the file at the root, and it is valid`() {
        assertEquals(Catalog.parse(file).blocks, Catalog.standard.blocks)
        assertEquals(listOf("weather"), Catalog.standard.blocks.map { it.name })
        assertEquals(listOf("weather", "health"), everything.blocks.map { it.name })
    }

    @Test
    fun `a block that is not released is not there`() {
        val catalog = Catalog.standard
        assertNull(catalog.block("health"))
        assertNull(catalog.operation("health", "steps"))
        assertFalse(catalog.blocks.any { it.name == "health" })
        assertTrue(catalog.blocks.all { it.released })
        assertFalse(catalog.ownAddresses)
    }

    @Test
    fun `a test can switch everything on, and the standard catalog stays as it is`() {
        assertEquals("Health", everything.block("health")!!.title)
        assertTrue(everything.blocks.all { it.released })
        assertTrue(everything.ownAddresses)
        assertNull(Catalog.standard.block("health"))
        assertFalse(Catalog.standard.ownAddresses)
    }

    @Test
    fun `switching a block on in the file is all it takes`() {
        val on = Catalog.parse(block("health") { it.with("released", JsonPrimitive(true)) })
        assertEquals(listOf("weather", "health"), on.blocks.map { it.name })
        val off = Catalog.parse(block("weather") { it.with("released", JsonPrimitive(false)) })
        assertEquals(emptyList<String>(), off.blocks.map { it.name })
        assertTrue(Catalog.parse(JsonObject(root + ("ownAddresses" to JsonPrimitive(true))).toString()).ownAddresses)
    }

    /** Or switching it on later could bring in a mistake that nobody saw. */
    @Test
    fun `what is not released is checked like the rest`() {
        assertThrows(IllegalArgumentException::class.java) {
            Catalog.parse(operation("health", "steps") { it.with("positions", json.parseToJsonElement("""{"from":2}""")) })
        }
        assertThrows(IllegalArgumentException::class.java) { Catalog.parse(block("health") { it.with("title", JsonPrimitive("weather")) }) }
    }

    @Test
    fun `names are unique`() {
        val blocks = everything.blocks
        assertEquals(blocks.size, blocks.map { it.name }.toSet().size)
        for (block in blocks) assertEquals(block.name, block.operations.size, block.operations.map { it.name }.toSet().size)
    }

    @Test
    fun `finds a block and an operation, and nothing that is not there`() {
        val catalog = everything
        assertEquals("Weather", catalog.block("weather")!!.title)
        assertEquals("Heart rate", catalog.operation("health", "heart_rate")!!.title)
        assertNull(catalog.block("location"))
        assertNull(catalog.block("Weather"))
        assertNull(catalog.operation("weather", "steps"))
        assertNull(catalog.operation("nothing", "forecast"))
    }

    @Test
    fun `says what a service is`() {
        val weather = Catalog.standard.block("weather")!!
        assertEquals(BlockKind.SERVICE, weather.kind)
        assertFalse(weather.isPrivate)
        assertEquals("Open-Meteo", weather.service)
        assertEquals(listOf("api.open-meteo.com", "geocoding-api.open-meteo.com"), weather.hosts)
        assertNotNull(weather.credit)
        assertEquals("none", weather.auth)
        assertNull(weather.maxDays)
        assertEquals(listOf("forecast", "past_days", "find_place"), weather.operations.map { it.name })
        val forecast = weather.operation("forecast")!!
        assertEquals(mapOf("latitude" to 2, "longitude" to 2), forecast.positions)
        assertEquals(listOf(1800, 86400, 30, 200), listOf(forecast.freshFor, forecast.usableFor, forecast.perHour, forecast.perDay))
    }

    @Test
    fun `says what a phone block is`() {
        val health = everything.block("health")!!
        assertEquals(BlockKind.PHONE, health.kind)
        assertTrue(health.isPrivate)
        assertEquals(30, health.maxDays)
        assertNull(health.service)
        assertEquals(emptyList<String>(), health.hosts)
        assertEquals(listOf("steps", "heart_rate", "weight", "sleep", "exercise"), health.operations.map { it.name })
        // What the phone answers is never kept.
        for (operation in health.operations) assertEquals(operation.name, listOf(null, null), listOf(operation.freshFor, operation.usableFor))
    }

    @Test
    fun `only the place search returns text, and nothing keeps sending yet`() {
        for (block in everything.blocks) for (operation in block.operations) {
            assertEquals(operation.name, block.name == "weather" && operation.name == "find_place", operation.text)
            assertFalse(operation.name, operation.live)
        }
    }

    @Test
    fun `says what the place search takes and returns`() {
        val search = Catalog.standard.operation("weather", "find_place")!!
        assertTrue(search.says.contains("sends the name you search for"))
        assertEquals(emptyMap<String, Int>(), search.positions)
        // Fresh for a day, usable for 30 days.
        assertEquals(listOf(86400, 2592000, 30, 200), listOf(search.freshFor, search.usableFor, search.perHour, search.perDay))
        val berlin = schema("""{"name":"Berlin","region":"State of Berlin","country":"Germany","latitude":52.52,"longitude":13.41}""")
        fun places(vararg place: JsonObject) = JsonObject(mapOf("places" to JsonArray(place.toList())))
        assertNull(search.problemWithAnswer(places(berlin, berlin, berlin, berlin, berlin)))
        assertNull(search.problemWithAnswer(places()))
        assertNull(search.problemWithAnswer(places(berlin.with("region", null))))
        assertNull(search.problemWithAnswer(places(berlin.with("name", JsonPrimitive("x".repeat(100))))))
        val wrong = mapOf(
            "six places" to places(berlin, berlin, berlin, berlin, berlin, berlin),
            "a name that is too long" to places(berlin.with("name", JsonPrimitive("x".repeat(101)))),
            "a region that is too long" to places(berlin.with("region", JsonPrimitive("x".repeat(101)))),
            "a country that is too long" to places(berlin.with("country", JsonPrimitive("x".repeat(101)))),
            "no name" to places(berlin.with("name", null)),
            "an empty name" to places(berlin.with("name", JsonPrimitive(""))),
            "no country" to places(berlin.with("country", null)),
            "no position" to places(berlin.with("longitude", null)),
            "a position off the map" to places(berlin.with("latitude", JsonPrimitive(90.5))),
            "a field of its own" to places(berlin.with("population", JsonPrimitive(3426354))),
            "a name that is a number" to places(berlin.with("name", JsonPrimitive(7))),
        )
        for ((reason, answer) in wrong) assertNotNull(reason, search.problemWithAnswer(answer))
    }

    /** The request is code in the companion. A catalog that could say where to ask would be a way to ask anywhere. */
    @Test
    fun `holds no address`() {
        assertFalse(file.contains("://"))
        assertFalse(file.contains("www."))
        for (host in everything.blocks.flatMap { it.hosts }) assertFalse(host, host.contains("/") || host.contains(":"))
    }

    @Test
    fun `refuses a catalog with a mistake`() {
        val open = """{"type":"object","additionalProperties":false,"properties":{"days":{"type":"array","maxItems":7,"items":{"type":"object","properties":{}}}}}"""
        val endless = """{"type":"object","additionalProperties":false,"properties":{"days":{"type":"array","items":{"type":"boolean"}}}}"""
        val anyNumber = """{"type":"object","additionalProperties":false,"properties":{"high":{"type":"number","maximum":60}}}"""
        val wrong = mapOf(
            "not JSON" to "hello",
            "no blocks" to "{}",
            "an unknown field" to JsonObject(root + ("url" to JsonPrimitive("x"))).toString(),
            "a block twice" to JsonObject(root + ("blocks" to JsonArray(root.blocks() + root.blocks()))).toString(),
            "not said whether own addresses are on" to JsonObject(root - "ownAddresses").toString(),
            "not said whether it is released" to block("health") { it.with("released", null) },
            "a name that means something else" to block("weather") { it.with("name", JsonPrimitive("web")) },
            "a title twice" to block("health") { it.with("title", JsonPrimitive("weather")) },
            "a service without hosts" to block("weather") { it.with("hosts", null) },
            "a service without a credit" to block("weather") { it.with("credit", null) },
            "an address as a host" to block("weather") { it.with("hosts", json.parseToJsonElement("""["https://api.open-meteo.com/v1/"]""")) },
            "a key, which this version can't keep" to block("weather") { it.with("auth", JsonPrimitive("key")) },
            "a phone block with a service" to block("health") { it.with("service", JsonPrimitive("Someone")) },
            "a phone block with hosts" to block("health") { it.with("hosts", json.parseToJsonElement("""["example.org"]""")) },
            "a phone block that is cached" to
                operation("health", "steps") { it.with("freshFor", JsonPrimitive(60)).with("usableFor", JsonPrimitive(60)) },
            "a service that is not cached" to operation("weather", "forecast") { it.with("freshFor", null) },
            "usable for less time than fresh" to operation("weather", "forecast") { it.with("usableFor", JsonPrimitive(60)) },
            "an operation twice" to block("weather") { it.with("operations", JsonArray(it.operations() + it.operations())) },
            "no limit" to operation("weather", "forecast") { it.with("perDay", null) },
            "not said whether it is private" to block("health") { it.with("private", null) },
            "not said whether it returns text" to operation("weather", "forecast") { it.with("text", null) },
            "values that are not closed" to
                operation("weather", "forecast") { it.with("params", JsonObject(it.getValue("params").jsonObject - "additionalProperties")) },
            "an answer that is not an object" to operation("weather", "forecast") { it.with("result", schema("""{"type":"array"}""")) },
            "an open object inside the answer" to operation("weather", "forecast") { it.with("result", schema(open)) },
            "a list of any length" to operation("weather", "forecast") { it.with("result", schema(endless)) },
            "a number of any size" to operation("weather", "forecast") { it.with("result", schema(anyNumber)) },
            "a text of any length" to operation("weather", "forecast") { it.with("result", place("""{"type":"string"}""")).with("text", JsonPrimitive(true)) },
            "text that is not marked" to operation("weather", "forecast") { it.with("result", place("""{"type":"string","maxLength":80}""")) },
            "marked as text without any" to operation("weather", "forecast") { it.with("text", JsonPrimitive(true)) },
            "a keyword outside the subset" to
                operation("weather", "forecast") { it.with("result", place("""{"type":"string","maxLength":80,"pattern":"(a+)+"}""")).with("text", JsonPrimitive(true)) },
            "a reference" to operation("weather", "forecast") { it.with("result", schema("""{"type":"object","additionalProperties":false,"properties":{},"${'$'}ref":"#"}""")) },
            "a position that is no value" to operation("weather", "forecast") { it.with("positions", json.parseToJsonElement("""{"altitude":2}""")) },
            "a position that is not a number" to operation("weather", "forecast") { it.with("positions", json.parseToJsonElement("""{"days":2}""")) },
            "a position on a phone's days" to operation("health", "steps") { it.with("positions", json.parseToJsonElement("""{"from":2}""")) },
        )
        for ((reason, text) in wrong) assertThrows(reason, IllegalArgumentException::class.java) { Catalog.parse(text) }
    }

    /** So that the refusals above are not all for some other reason. */
    @Test
    fun `accepts text that has a longest length and is marked`() {
        val text = operation("weather", "forecast") {
            it.with("result", place("""{"type":"string","maxLength":80}""")).with("text", JsonPrimitive(true))
        }
        assertTrue(Catalog.parse(text).operation("weather", "forecast")!!.text)
    }

    private fun schema(text: String) = json.parseToJsonElement(text).jsonObject

    private fun place(field: String) = schema("""{"type":"object","additionalProperties":false,"properties":{"place":$field}}""")

    private fun JsonObject.blocks() = getValue("blocks").jsonArray

    private fun JsonObject.operations() = getValue("operations").jsonArray

    private fun JsonObject.with(name: String, value: JsonElement?) = JsonObject(if (value == null) this - name else this + (name to value))

    private fun named(name: String, change: (JsonObject) -> JsonObject): (JsonElement) -> JsonElement =
        { if (it.jsonObject.getValue("name").jsonPrimitive.content == name) change(it.jsonObject) else it }

    /** The catalog with one block changed. */
    private fun block(name: String, change: (JsonObject) -> JsonObject): String =
        JsonObject(root + ("blocks" to JsonArray(root.blocks().map(named(name, change))))).toString()

    private fun operation(block: String, name: String, change: (JsonObject) -> JsonObject): String =
        block(block) { it.with("operations", JsonArray(it.operations().map(named(name, change)))) }
}
