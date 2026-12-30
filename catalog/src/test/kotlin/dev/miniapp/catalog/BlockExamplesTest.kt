package dev.miniapp.catalog

import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The examples that keep the builder's small copy of the gateway and the real one alike for blocks. Both run them
 * later. Here they are only read: the file must have its form, cover every method and refusal, and agree with the catalog.
 */
class BlockExamplesTest {
    private val examples =
        json.parseToJsonElement(File("../builder/contract/block-examples.json").readText()).jsonObject
    private val sessions = examples.getValue("sessions").jsonArray.map { it.jsonObject }

    private val methods = setOf(
        "access/list",
        "blocks/call",
        "blocks/stop",
        "web/get",
        "notifications/set",
        "notifications/list",
        "notifications/cancel",
    )
    private val refusals = setOf(
        "APP_ACCESS_MISSING", "ACCESS_OFF", "NEEDS_SCREEN", "PHONE_SETTING_OFF", "PHONE_UNSUPPORTED", "OFFLINE",
        "SERVICE_FAILED",
        "LIMIT_REACHED", "INVALID_INPUT",
    )
    private val given = setOf("access", "grants", "standIns", "web", "notifications")

    @Test
    fun `the file has the form that its first lines describe`() {
        assertEquals(setOf("about", "today", "now", "access", "sessions"), examples.keys)
        LocalDate.parse(examples.text("today")!!)
        LocalDateTime.parse(examples.text("now")!!)
        assertEquals(sessions.size, sessions.map { it.text("name") }.toSet().size)
        val problems = sessions.flatMap { session ->
            val wrong = mutableListOf<String>()
            if (!setOf("name", "as", "given", "exchanges").containsAll(session.keys)) wrong += "has an unknown field"
            if (session.text("as") !in setOf("screen", "readOnlyTool", "changingTool"))
                wrong += "runs as something unknown"
            if (!given.containsAll(session.part("given").keys)) wrong += "is given something unknown"
            session.exchanges().forEachIndexed { i, exchange ->
                problemWith(exchange)?.let { wrong += "exchange $i $it" }
            }
            wrong.map { "${session.text("name")}: $it" }
        }
        assertEquals(emptyList<String>(), problems)
    }

    private fun problemWith(exchange: JsonObject): String? {
        val kind = exchange.keys.intersect(setOf("send", "person", "change", "wait")).singleOrNull()
            ?: return "is not one of the four kinds"
        val late = (exchange["later"] as? JsonArray).orEmpty().map { it.jsonObject }
        return when {
            late.any { it.text("ticket")?.startsWith("$") != true } ->
                "has a late answer without the name of its ticket"
            late.any { !it.answersOnce() || it.keys.size != 2 } ->
                "has a late answer that is not one result or one error"
            late.any {
                it["result"] != null && it.part("result").keys != setOf("data", "fetchedAt", "stale")
            } -> "has a late result without data, fetchedAt and stale"
            late.any { it["error"] != null && !it.refuses() } -> "has a late error that is no known refusal"
            kind == "send" -> when {
                !setOf("send", "result", "error", "later").containsAll(exchange.keys) -> "has an unknown field"
                exchange.part("send").text("method") !in methods -> "sends an unknown method"
                !exchange.answersOnce() -> "needs either a result or an error"
                exchange["error"] != null && !exchange.refuses() -> "has an error that is no known refusal"
                else -> null
            }
            kind == "person" -> when {
                !setOf("person", "operations", "later").containsAll(exchange.keys) -> "has an unknown field"
                exchange.text("person") !in setOf("allow", "not_now") -> "has an answer the person can't give"
                else -> null
            }
            kind == "change" ->
                if (exchange.keys == setOf("change") && given.containsAll(exchange.part("change").keys)) null
                else "changes something unknown"
            else ->
                if (exchange.keys == setOf("wait") && ((exchange["wait"] as? JsonPrimitive)?.intOrNull ?: 0) > 0) null
                else "waits for no time"
        }
    }

    @Test
    fun `every new method and every refusal has an example`() {
        val sent = sessions.flatMap { it.exchanges() }.mapNotNull { it["send"]?.jsonObject?.text("method") }.toSet()
        assertEquals(methods, sent)
        val refused =
            sessions.flatMap {
                it.exchanges()
            }.flatMap { listOf(it) + (it["later"] as? JsonArray).orEmpty().map { late -> late.jsonObject } }
                .mapNotNull { it["error"]?.jsonObject?.text("reason") }.toSet()
        assertEquals(refusals, refused)
    }

    @Test
    fun `the hidden page gets every new method refused`() {
        for (hidden in listOf("readOnlyTool", "changingTool")) {
            val exchanges = sessions.filter { it.text("as") == hidden }.flatMap { it.exchanges() }
            assertEquals(hidden, methods, exchanges.map { it.part("send").text("method") }.toSet())
            assertEquals(hidden, setOf("NEEDS_SCREEN"), exchanges.map { it.part("error").text("reason") }.toSet())
        }
    }

    @Test
    fun `every ticket is answered once, and only after it was given`() {
        val problems = sessions.flatMap { session ->
            val waiting = mutableSetOf<String>()
            val wrong = mutableListOf<String>()
            for (exchange in session.exchanges()) {
                exchange.part("result").text("ticket")?.let {
                    if (!it.startsWith("$") || !waiting.add(it)) wrong += "$it is given twice or has no name"
                }
                for (late in (exchange["later"] as? JsonArray).orEmpty()) {
                    val ticket = late.jsonObject.text("ticket").orEmpty()
                    if (!waiting.remove(ticket)) wrong += "$ticket is answered but not waiting"
                }
            }
            (wrong + waiting.map { "$it is never answered" }).map { "${session.text("name")}: $it" }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun `what a session declares and is given is in the catalog`() {
        val problems = sessions.flatMap { session ->
            val wrong = mutableListOf<String>()
            val access =
                (session.part("given")["access"] ?: examples.getValue("access")).jsonArray.map { it.jsonObject }
            val declared = access.associate { (it.text("name") ?: it.text("capability")!!) to it.list("operations") }
            for (asked in access.filter { it.text("capability") == "block" }) {
                val block = everything.block(asked.text("name")!!)
                if (block == null || asked.list("operations").any {
                        block.operation(it) == null
                    }
                ) wrong += "declares ${asked.text("name")}, which is not in the catalog"
            }
            // What a session is given first, and every change of it later.
            for (state in listOf(session.part("given")) + session.exchanges().map { it.part("change") }) {
                for ((name, grant) in state.part("grants")) {
                    val allowed = (grant as? JsonObject)?.list("operations").orEmpty()
                    if (name !in declared || !declared.getValue(name).containsAll(allowed))
                        wrong += "grants $name, which it didn't declare"
                }
                for ((name, case) in state.part("standIns")) {
                    val standIn = StandIn.of(name.substringBefore('.'), name.substringAfter('.'))
                    if (standIn == null || (case as JsonPrimitive).content !in standIn.caseNames)
                        wrong += "has no stand-in $name $case"
                }
            }
            wrong.map { "${session.text("name")}: $it" }
        }
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun `values and answers fit the catalog, and refused values don't`() {
        val problems = sessions.flatMap { session ->
            val wrong = mutableListOf<String>()
            val asked = mutableMapOf<String, Operation>()
            session.exchanges().forEachIndexed { i, exchange ->
                val call = exchange.part("send").takeIf { it.text("method") == "blocks/call" }?.part("params")
                val operation = call?.let {
                    everything.operation(it.text("block").orEmpty(), it.text("operation").orEmpty())
                }
                if (call != null && operation != null) {
                    val values = call["params"] as? JsonObject
                    val fits = values != null && operation.problemWith(values) == null
                    val shouldFit = exchange.part("error").text("reason") != "INVALID_INPUT"
                    if (fits != shouldFit)
                        wrong += "exchange $i: the values ${if (fits) "fit" else "don't fit"} the catalog"
                    exchange.part("result").text("ticket")?.let { asked[it] = operation }
                }
                for (late in (exchange["later"] as? JsonArray).orEmpty().map { it.jsonObject }) {
                    val result = late["result"] as? JsonObject ?: continue
                    val stale = result["stale"] as? JsonPrimitive
                    if (stale?.content != "*" && stale?.booleanOrNull == null)
                        wrong += "exchange $i: stale is not true or false"
                    val data = result["data"] as? JsonObject ?: continue
                    asked[late.text("ticket").orEmpty()]?.problemWithAnswer(data)?.let { wrong += "exchange $i: $it" }
                }
            }
            wrong.map { "${session.text("name")}: $it" }
        }
        assertEquals(emptyList<String>(), problems)
    }

    private fun JsonObject.exchanges() = getValue("exchanges").jsonArray.map { it.jsonObject }

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** An object inside, or an empty one. */
    private fun JsonObject.part(name: String) = this[name] as? JsonObject ?: JsonObject(emptyMap())

    private fun JsonObject.list(name: String) =
        (this[name] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }

    private fun JsonObject.answersOnce() = (this["result"] == null) != (this["error"] == null)

    private fun JsonObject.refuses() =
        part("error")["code"] == JsonPrimitive(-32000) && part("error").text("reason") in refusals
}
