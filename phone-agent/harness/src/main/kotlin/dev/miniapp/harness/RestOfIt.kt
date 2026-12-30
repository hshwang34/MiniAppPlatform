package dev.miniapp.harness

import dev.miniapp.harness.LeftOut.texts
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Whether a sentence may ask for something beside what was just saved. Asking the model takes as long as the change
 * itself, so there has to be a sign: a part with a name, a number or an order that has nothing to do with what is saved.
 */
internal object RestOfIt {
    private val ends = Regex("""(?<=[.!?;])\s+|\s(?:and|also|plus)\s""", RegexOption.IGNORE_CASE)
    private val orders =
        Regex(
            """\b(delete|remove|add|change|mark|set|put|log|save|update|tick|cross|make|move|rename|take)\b""",
            RegexOption.IGNORE_CASE,
        )

    private val further = Regex("""\b(another|too|as well|one more|the other)\b""", RegexOption.IGNORE_CASE)
    private val thing = Regex("""\b(?:the|my|our|an?) (\p{L}+)""", RegexOption.IGNORE_CASE)

    /** "Can you fix that?" is no question. */
    private val please = Regex("""\b(can|could|will|would) you\b""", RegexOption.IGNORE_CASE)

    fun mayBeLeft(said: String, saved: List<Turn.Used>, tools: List<AgentTool>): Boolean {
        val parts = said.split(ends).filter { it.isNotBlank() }
        if (parts.size < 2) return false
        val held = saved.flatMap { used ->
            used.call.values.filterKeys {
                !it.startsWith("_")
            }.flatMap { (name, value) -> value.texts() + name.replace('_', ' ') } +
                used.result.orEmpty().filterKeys { it == Conversation.SAVED }.values.flatMap { it.shownTexts() } +
                tools.filter { it.name.substringBefore('/') == used.call.tool.substringBefore('/') }.map { it.appName } +
                used.call.tool.substringAfter('/').substringAfter('-', "").replace('_', ' ')
        }.flatMap { it.words() }.toSet()
        val numbers = held.mapNotNull { it.toDoubleOrNull() }.toSet()
        fun String.isNew() = words().let { words ->
            words.isNotEmpty() && words.none { word ->
                MeantItem.commands.any { it.isLike(word) } || held.any { it.isLike(word) }
            }
        }
        // "The broom is back and the rake too", and "add milk and eggs" when only the milk was added.
        val another = parts.drop(1).any { part ->
            thing.findAll(part).any {
                it.groupValues[1].isNew()
            } || further.containsMatchIn(part) && further.replace(part, " ").split(' ').any { it.isNew() }
        }
        val listed =
            saved.flatMap { it.call.values.values.flatMap { value -> value.texts() } }.filter { it.isNotBlank() }.any {
                    text,
                ->
                Regex("\\b${Regex.escape(text)} (?:and|plus|&) (?:an? |some )?(\\p{L}+)", RegexOption.IGNORE_CASE).findAll(
                    said,
                ).any { it.groupValues[1].isNew() }
            }
        if (another || listed) return true
        return parts.any { part ->
            val names = LeftOut.names(part).flatMap { it.words() }
            val words = part.words().filterNot { it in MeantItem.commands || orders.matches(it) }
            fun String.isHeld() = held.any { it.isLike(this) }
            names.any { !it.isHeld() } || words.any { it[0].isDigit() && it.toDoubleOrNull() !in numbers } ||
                (orders.containsMatchIn(part) || '?' in part && !please.containsMatchIn(part)) && words.any {
                    !it.isHeld()
                }
        }
    }

    private fun JsonElement.shownTexts(): List<String> = when (this) {
        is JsonObject -> filterKeys { !it.startsWith("_") }.values.flatMap { it.shownTexts() }
        is kotlinx.serialization.json.JsonArray -> flatMap { it.shownTexts() }
        else -> texts()
    }
}
