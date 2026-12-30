package dev.miniapp.harness

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Puts recorded calls through the checks, without a model. Reads one JSON object per line and writes one per line.
 * `phone-agent/eval/replay_checks.py` makes the input and counts the results.
 */
fun main(args: Array<String>) {
    val dates = DateFinder({ LocalDate.parse(args[0]) })
    for (line in generateSequence(::readLine)) {
        val case = Json.parseToJsonElement(line).jsonObject
        val said = case.text("said")
        val tools = case.tools()
        val talk = case.before() + Turn.Person(said)
        var state: Checked = Checked.Fine(case.getValue("call").jsonObject.call())
        var failed = ""
        val repairs = mutableListOf<String>()
        for ((name, check) in Checks.named) {
            val next = check.check((state as Checked.Fine).call, Situation(said, talk, tools, dates.find(talk)))
            state = next
            if (next is Checked.Wrong) {
                failed = name
                break
            }
            repairs += (next as Checked.Fine).repairs
        }
        println(
            buildJsonObject {
                put("id", case.text("id"))
                put("failed", failed)
                put("reason", (state as? Checked.Wrong)?.reason.orEmpty())
                put("repairs", repairs.joinToString("; "))
                (state as? Checked.Fine)?.let { put("values", it.call.values) }
                put("dates", dates.find(said).joinToString(" ") { it.asFact() })
            },
        )
    }
}

internal fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
internal fun JsonObject.call() = Call(text("tool"), this["values"] as? JsonObject ?: JsonObject(emptyMap()))

internal fun JsonObject.tools() = getValue("tools").jsonArray.map {
    val tool = it.jsonObject
    AgentTool(
        tool.text("name"),
        tool.text("app"),
        tool.text("description"),
        tool.getValue("inputs").jsonObject,
        tool.getValue("changes").jsonPrimitive.boolean,
    )
}

internal fun JsonObject.before(): List<Turn> = getValue("before").jsonArray.map { turn ->
    val it = turn.jsonObject
    when {
        "person" in it -> Turn.Person(it.text("person"))
        "assistant" in it -> Turn.Assistant(it.text("assistant"))
        else -> Turn.Used(it.getValue("call").jsonObject.call(), it["result"]?.jsonObject)
    }
}
