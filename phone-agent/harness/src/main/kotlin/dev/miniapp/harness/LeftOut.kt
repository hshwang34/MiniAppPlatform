package dev.miniapp.harness

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A small model fills in what a tool needs and forgets the rest: "Amir and I walked at the bay" is saved without Amir.
 * Code can't know where Amir belongs, but it can see that the name was said, isn't in the call, and that there is a free
 * place for it. Then the model is asked once more. The second answer can only fill in, and never change what was there.
 */
internal object LeftOut {
    /** What to tell the model, or null if nothing seems to be missing. */
    fun hint(call: Call, situation: Situation): String? {
        val tool = situation.tool(call)
        if (!call.tool.substringAfter('/').startsWith("add-")) return null
        val free =
            (tool.inputs["properties"] as? JsonObject).orEmpty().filterKeys {
                !it.startsWith("_") && it !in call.values
            }
                .mapValues { it.value as? JsonObject ?: JsonObject(emptyMap()) }
        if (free.isEmpty()) return null
        val days = situation.dates.joinToString(" ") { it.words }.words()
        val used = call.values.values.flatMap { it.texts() }.flatMap { it.words() } + tool.appName.words() +
            call.tool.substringAfter("/add-").replace('_', ' ').words() + days
        fun String.isUsed() = used.any { it.isLike(this) }

        val names = if (free.values.none {
                it.takesText()
            }
        ) emptyList() else names(situation.said).filterNot { it.lowercase().isUsed() }
        val said = situation.said.words()
        val fields = free.filter { (name, field) ->
            val about = (listOf(name.replace('_', ' '), field["title"].text()) + field.choices()).flatMap { it.words() }
            about.any { word -> !word.isUsed() && said.any { it.isLike(word) } }
        }.keys
        if (names.isEmpty() && fields.isEmpty()) return null
        val also = if (names.isEmpty()) "" else " The person also said ${names.distinct().joinToString()}."
        // A name can go into any free text.
        val empty = free.filter { (name, field) -> name in fields || names.isNotEmpty() && field.takesText() }.keys
        return "Something may be missing.$also Still empty: ${empty.joinToString()}. " +
            "Give the whole call again with everything the person said. If nothing is missing, give the same call again."
    }

    /** [first] with what [second] fills in, as far as the person said it. */
    fun filledIn(first: Call, second: Call, situation: Situation): Call {
        val said = situation.said.words()
        val more = second.values.filter { (name, value) ->
            val words = value.texts().flatMap { it.words() }
            name !in first.values && !name.startsWith("_") && (
                words.isEmpty() || (value as? JsonPrimitive)?.isString == false ||
                    words.all { word -> said.any { it.isLike(word) } }
                )
        }
        return Call(first.tool, JsonObject(first.values + more))
    }

    /** Words with a capital. At the start of a sentence every word has one, so there it takes a sign that it is a name. */
    internal fun names(said: String): List<String> = Regex("""\p{L}[\p{L}\p{M}'’-]*""").findAll(said).filter { match ->
        val word = match.value
        val starts = said.take(match.range.first).trimEnd().let { it.isEmpty() || it.last() in ".!?:;" }
        val after = said.drop(match.range.last + 1)
        word[0].isUpperCase() && word.length > 2 && (!starts || after.startsWith(" and "))
    }.map { it.value.removeSuffix("'s").removeSuffix("’s") }.toList()

    private fun JsonObject.takesText(): Boolean = when (this["type"].text()) {
        "string" -> "enum" !in this && "format" !in this
        "array" -> (this["items"] as? JsonObject)?.takesText() == true
        else -> false
    }

    private fun JsonObject.choices() = (this["enum"] as? JsonArray).orEmpty().map { it.text() } +
        ((this["items"] as? JsonObject)?.get("enum") as? JsonArray).orEmpty().map { it.text() }

    private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull.orEmpty()

    internal fun JsonElement.texts(): List<String> = when (this) {
        is JsonPrimitive -> listOf(content)
        is JsonArray -> flatMap { it.texts() }
        is JsonObject -> values.flatMap { it.texts() }
    }
}
