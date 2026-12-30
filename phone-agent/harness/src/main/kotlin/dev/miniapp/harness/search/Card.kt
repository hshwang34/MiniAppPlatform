package dev.miniapp.harness.search

import dev.miniapp.core.Manifest
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolProvider
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** All that the search may read about one tool. The model never gets a card. */
internal data class Card(
    /** Such as `walks/add-walk`. */
    val tool: String,
    val app: String,
    val appName: String,
    val about: String,
    val name: String,
    val title: String,
    val does: String,
    val whenToUse: String,
    val tags: List<String>,
    val asks: List<String>,
    /** The titles of the fields and their choices, because "sad" may be a choice in a mood app. */
    val fields: List<String>,
    val alsoCalled: List<String>,
) {
    /** For the search by words. */
    fun words(): String {
        // Measured without these for tools that have words of their own.
        val also = if (whenToUse.isEmpty() && tags.isEmpty()) alsoCalled else emptyList()
        return (listOf(appName, name.replace('-', ' '), title) + fields + about + does + whenToUse + tags + asks + also).joinToString(
            " ",
        )
    }

    /** For the search by meaning. The tool counts with the closest one. */
    fun texts(): List<String> = listOf("$title. $does", whenToUse, tags.joinToString(", ")).filter { it.isNotEmpty() }

    fun appText(): String = "$appName. $about".trim()

    companion object {
        /** @param app the short name of the app in the names of its tools. */
        fun of(app: String, manifest: Manifest, tool: Tool): Card {
            val shared = tool.provider == ToolProvider.PLATFORM
            val type = if (shared) manifest.dataType(tool.name.substringAfter('-')) else null
            val words = manifest.searchWords(tool)
            return Card(
                "$app/${tool.name}", app, manifest.name, manifest.about.orEmpty(), tool.name, tool.label,
                if (type == null) tool.description else does(tool.name.substringBefore('-'), type.title),
                words.whenToUse.orEmpty(), words.tags, words.asks, fields(tool.inputSchema), type?.alsoCalled.orEmpty(),
            )
        }

        /** The gateway's own descriptions also hold rules for the model, which would only mislead a search. */
        private fun does(action: String, title: String) = when (action) {
            "find" -> "Finds and shows saved $title items."
            "add" -> "Saves a new $title."
            "change" -> "Changes or corrects a saved $title."
            else -> "Deletes or removes a saved $title."
        }

        private fun fields(inputs: JsonObject): List<String> {
            val seen = mutableSetOf<String>()
            return (inputs["properties"] as? JsonObject).orEmpty().flatMap { (name, value) ->
                // Filters such as `day-from` repeat the field `day`, and `_sort` and the like are the platform's own.
                if (name.startsWith("_") || !seen.add(name.substringBefore('-'))) return@flatMap emptyList()
                val field = value as? JsonObject ?: return@flatMap emptyList()
                val title = (field["title"] as? JsonPrimitive)?.content ?: name
                listOf(title) + field.choices() + (field["items"] as? JsonObject)?.choices().orEmpty()
            }
        }

        private fun JsonObject.choices() =
            (get("enum") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
    }
}
