package dev.miniapp.harness

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Keeps a request small enough for the model, which can read about 4,000 tokens and has to answer inside them too.
 *
 * What is oldest goes first: whole exchanges of the conversation, then the last items of long search results. What the
 * person just said, the tools and the rules always stay.
 *
 * @param characters all that a prompt may have. Counting tokens exactly would need the model's own file.
 */
class Room(private val characters: Int = 9_000) {
    fun fit(request: ModelRequest): ModelRequest {
        val fixed = Prompts.SYSTEM.length + request.facts.sumOf { it.length } + (request.correction?.length ?: 0) +
            request.tools.sumOf { it.name.length + it.appName.length + it.description.length + it.inputs.toString().length }
        fun fits(talk: List<Turn>) = fixed + talk.sumOf { it.size() } <= characters
        var talk = request.talk
        while (!fits(talk)) {
            val second = talk.withIndex().drop(1).firstOrNull { it.value is Turn.Person }?.index ?: break
            talk = talk.drop(second)
        }
        while (!fits(talk)) {
            val longest = talk.withIndex().filter { (_, turn) -> turn is Turn.Used && turn.result?.longestList() != null }
                .maxByOrNull { it.value.size() } ?: break
            val used = longest.value as Turn.Used
            val result = used.result!!
            val (name, items) = result.longestList()!!
            val shorter = JsonObject(result + (name to JsonArray(items.take(items.size / 2))) + ("more" to JsonPrimitive(true)))
            talk = talk.toMutableList().also { it[longest.index] = used.copy(result = shorter) }
        }
        return request.copy(talk = talk)
    }

    private fun JsonObject.longestList(): Pair<String, JsonArray>? = entries
        .mapNotNull { (name, value) -> (value as? JsonArray)?.takeIf { it.size > 1 }?.let { name to it } }
        .maxByOrNull { (_, list: JsonElement) -> list.toString().length }

    private fun Turn.size() = when (this) {
        is Turn.Person -> said.length
        is Turn.Assistant -> said.length
        is Turn.Used -> call.tool.length + call.values.toString().length + (result?.toString()?.length ?: 0)
    }
}
