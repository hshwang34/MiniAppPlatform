package dev.miniapp.harness

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Gives each saved item of a conversation a number that the model uses instead of its id and version. Code puts the id
 * and the newest version that was shown back in. A number that was never shown stays, and the checks stop that call.
 */
internal class ItemNumbers(talk: List<Turn>) {
    private val versions = LinkedHashMap<JsonElement, JsonElement?>()
    private val numbers: Map<JsonElement, Int>

    init {
        for (turn in talk) if (turn is Turn.Used) turn.result?.let(::collect)
        numbers = versions.keys.withIndex().associate { (n, id) -> id to n + 1 }
    }

    private fun collect(value: JsonElement) {
        when (value) {
            is JsonObject -> {
                value[ID]?.let { versions[it] = value[VERSION] }
                value.values.forEach(::collect)
            }
            is JsonArray -> value.forEach(::collect)
            else -> Unit
        }
    }

    fun forModel(request: ModelRequest) = request.copy(
        talk = request.talk.map { turn ->
            if (turn !is Turn.Used) turn
            else Turn.Used(
                Call(turn.call.tool, numbered(turn.call.values) as JsonObject),
                turn.result?.let { numbered(it) as JsonObject },
            )
        },
        correction = request.correction?.let { why ->
            why + numbers[request.about]?.let { " It is probably $NUMBER $it." }.orEmpty()
        },
        tools = request.tools.map { it.copy(inputs = it.inputs.numberedInputs()) },
    )

    fun fromModel(call: Call): Call {
        val number = call.values[NUMBER] ?: return call
        val id = (number as? JsonPrimitive)?.content?.trim()?.toLongOrNull()?.let { n ->
            numbers.entries.find { it.value.toLong() == n }?.key
        }
        val version = id?.let { versions[it] }
        return Call(
            call.tool,
            JsonObject(
                mapOf(
                    ID to (id ?: JsonPrimitive("no item ${number.toString().take(20)}")),
                    VERSION to (version ?: JsonPrimitive(1)),
                ) +
                    (call.values - NUMBER),
            ),
        )
    }

    private fun numbered(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> {
            val rest = (value - VERSION - ID).mapValues { numbered(it.value) }
            val number = value[ID]?.let { numbers[it] }
            if (ID !in value) JsonObject(value.mapValues { numbered(it.value) })
            else JsonObject((if (number == null) emptyMap() else mapOf(NUMBER to JsonPrimitive(number))) + rest)
        }
        is JsonArray -> JsonArray(value.map(::numbered))
        else -> value
    }

    private fun JsonObject.numberedInputs(): JsonObject {
        val fields = this["properties"] as? JsonObject ?: return this
        if (ID !in fields || VERSION !in fields) return this
        val number = buildJsonObject {
            put("type", "integer")
            put("description", "The $NUMBER of the item in a find result.")
        }
        val required =
            (this["required"] as? JsonArray).orEmpty().filter { (it as? JsonPrimitive)?.content !in setOf(ID, VERSION) }
        return JsonObject(
            this + ("properties" to JsonObject(mapOf(NUMBER to number) + (fields - ID - VERSION))) +
                ("required" to JsonArray(listOf(JsonPrimitive(NUMBER)) + required)),
        )
    }

    companion object {
        const val ID = "_id"
        const val VERSION = "_version"
        /** No field of an app can be mistaken for it, since the platform's own inputs start with a line as well. */
        const val NUMBER = "_item"
    }
}
