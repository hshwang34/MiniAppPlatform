package dev.miniapp.harness

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * A change in one run of the model. The usual way takes three or four: search, read the items, propose, think again.
 * Here the model writes which item it is in the person's words, and code finds that item and checks everything.
 *
 * The tool keeps its name. When an item was shown, the tool that takes this item stands in its place.
 */
internal object DirectChange {
    /** No field of an app starts with a line, so this is always ours. */
    const val WHICH = "_which"

    fun isDirect(tool: AgentTool) = WHICH in (tool.inputs["properties"] as? JsonObject).orEmpty()

    /** The form of a platform tool that changes or deletes an item, with words in place of the id and the version. */
    fun of(tool: AgentTool): AgentTool {
        val fields = (tool.inputs["properties"] as? JsonObject).orEmpty()
        val which = buildJsonObject {
            put("type", "string")
        }
        val required =
            (tool.inputs["required"] as? JsonArray).orEmpty().filter {
                (it as? JsonPrimitive)?.contentOrNull !in setOf(ItemNumbers.ID, ItemNumbers.VERSION)
            }
        return tool.copy(
            description = tool.description.replace(
                "Fields that are left out stay as they are.",
                "Give only what is new.",
            ),
            inputs = JsonObject(
                tool.inputs + (
                    "properties" to JsonObject(
                        mapOf(WHICH to which) + (fields - ItemNumbers.ID - ItemNumbers.VERSION),
                    )
                    ) +
                    ("required" to JsonArray(listOf(JsonPrimitive(WHICH)) + required)),
            ),
        )
    }

    /**
     * Whether the new value depends on what is saved: "two more", "as well", "the same seat number". For a list, also "add
     * Ola" or "without Tom", because the whole list is written again. It doesn't when all of the new list was said: "the
     * guests are Ann and Bo". English so far, like the numbers.
     */
    fun needsOldValue(call: Call, item: JsonObject, said: String): Boolean {
        val given = call.values.filterKeys { !it.startsWith("_") }
        val words = said.words()
        return given.any { (name, value) ->
            value is JsonArray && (item[name] as? JsonArray).orEmpty().isNotEmpty() &&
                (
                    partly.containsMatchIn(said) || relative.containsMatchIn(said) || with(LeftOut) {
                        value.texts()
                    }.flatMap { it.words() }.any { word -> words.none { it.isLike(word) } }
                    )
        } ||
            given.any { (name, value) -> value.isNumberOrText() && item[name] != null } && relative.containsMatchIn(
                said,
            ) ||
            // "Add that it likes shade to the notes" keeps what the notes say.
            given.any { (name, value) ->
                (value as? JsonPrimitive)?.isString == true &&
                    !(item[name] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()
            } && further.containsMatchIn(said)
    }

    private val further = Regex("""\b(add|append|include|extend|remove|delete|without)\b""", RegexOption.IGNORE_CASE)

    private val partly =
        Regex(
            """\b(add|include|remove|delete|drop|without|swap|replace|instead|(take|leave) .{1,40} (off|out)|not)\b""",
            RegexOption.IGNORE_CASE,
        )
    private val relative = Regex(
        """\b(more|less|fewer|another|extra|additional|double|twice|halve|half of|same|as well|too|also|later|earlier|sooner|(up|down) by|by (\d+|an?|one|two|three))\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun JsonElement.isNumberOrText() =
        this is JsonPrimitive && (isString || contentOrNull?.toDoubleOrNull() != null)
}
