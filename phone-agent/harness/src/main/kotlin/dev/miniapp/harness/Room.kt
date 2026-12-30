package dev.miniapp.harness

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Keeps a request small enough for the model, which can read about 4,000 tokens and has to answer inside them too.
 *
 * The least likely tools go first, because without the conversation nobody can understand "make that nine". Then the
 * oldest exchanges go, and then the last items of long search results. What the person just said, the likeliest tools,
 * those that belong to something in the conversation, and the rules always stay.
 *
 * @param characters all that a prompt may have. Counting tokens exactly would need the model's own file.
 */
class Room(private val characters: Int = 9_000) {
    fun fit(request: ModelRequest): ModelRequest {
        var tools = request.tools
        // The size of what the model really gets, which is much shorter than the full tools.
        fun fits(talk: List<Turn>) = Prompts.of(request.copy(talk = talk, tools = tools), "").size() <= characters
        var talk = request.talk
        val kinds = talk.filterIsInstance<Turn.Used>().map { it.call.tool.kind() }.toSet()
        val spare = tools.filter { it.appName.isNotEmpty() && it.name.kind() !in kinds }.drop(LIKELIEST).toMutableList()
        while (!fits(talk) && spare.isNotEmpty()) tools = tools - spare.removeAt(spare.lastIndex)
        while (!fits(talk)) {
            val second = talk.withIndex().drop(1).firstOrNull { it.value is Turn.Person }?.index ?: break
            talk = talk.drop(second)
        }
        while (!fits(talk)) {
            val longest = talk.withIndex().filter { (_, turn) ->
                turn is Turn.Used && turn.result?.longestList() != null
            }
                .maxByOrNull { it.value.size() } ?: break
            val used = longest.value as Turn.Used
            val result = used.result!!
            val (name, items) = result.longestList()!!
            val shorter =
                JsonObject(result + (name to JsonArray(items.take(items.size / 2))) + ("more" to JsonPrimitive(true)))
            talk = talk.toMutableList().also { it[longest.index] = used.copy(result = shorter) }
        }
        return request.copy(talk = talk, tools = tools)
    }

    /** "walks/find-walk" and "walks/change-walk" are about the same kind of item. */
    private fun String.kind() = substringBefore('/') + "/" + substringAfter('/').substringAfter('-')

    private fun Prompt.size() =
        system.length + messages.toString().length + tools.toString().length + last.toString().length

    private companion object {
        const val LIKELIEST = 3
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
