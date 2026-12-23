package dev.miniapp.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What one request changed in one app, in the platform's words. */
data class SavedChanges(val appId: String, val appName: String, val changes: List<SavedChange>) {
    /** For example "Deleted 3 Days from Mood Year". Deletions come first, because they matter most. */
    fun inWords(names: Boolean = true): String = changes.groupBy { it.kind to it.typeTitle }
        .toSortedMap(compareByDescending<Pair<ChangeKind, String>> { it.first }.thenBy { it.second })
        .map { (what, of) ->
            val (kind, title) = what
            val (verb, place) = when (kind) {
                ChangeKind.CREATE -> "Added" to "to"
                ChangeKind.UPDATE -> "Changed" to "in"
                ChangeKind.DELETE -> "Deleted" to "from"
            }
            val name = of.singleOrNull()?.name?.takeIf { names }?.let { " “$it”" }.orEmpty()
            val count = if (of.size == 1) title + name else "${of.size} ${several(title)}"
            "$verb $count $place ${visibleText(appName)}"
        }.joinToString(". ")

    /** For the assistant, which gets the contents only while it may read the app. */
    fun forAssistant(mayRead: Boolean): JsonObject = buildJsonObject {
        put("summary", inWords(names = mayRead))
        if (mayRead) put("items", buildJsonArray {
            for (change in changes) addJsonObject {
                put("change", change.kind.name.lowercase())
                put("type", change.typeTitle)
                put("data", change.data)
            }
        })
    }
}

/**
 * @property name how the person would recognise the item, made safe to show. Null when nothing in it helps.
 * @property data as it is now, or as it was if the item is deleted.
 */
data class SavedChange(val kind: ChangeKind, val typeTitle: String, val name: String?, val data: JsonObject)

internal fun RecordChange.saved(manifest: Manifest) = SavedChange(
    kind, visibleText(typeTitle), name(manifest.dataType(type)), (after ?: before)?.data ?: JsonObject(emptyMap()),
)

/** The values that must be unique, or else the first text or number that the item has. */
internal fun RecordChange.name(type: DataType?): String? {
    val data = (after ?: before)?.data ?: return null
    val unique = type?.unique.orEmpty().mapNotNull { data[it].textOrNull() }
    val first = (type?.properties?.keys.orEmpty() + data.keys).firstNotNullOfOrNull { key ->
        data[key].textOrNull()?.takeIf { looks(it).isNotBlank() }
    }
    val text = visibleText(unique.joinToString(", ").ifBlank { first ?: return null })
    val start = text.start(MAX_ITEM_NAME)
    return if (start.length < text.length) "$start…" else start
}

private const val MAX_ITEM_NAME = 40

/** The person writes their apps in any language, so only plain English endings are changed. */
private fun several(title: String): String {
    val last = title.lastOrNull() ?: return "items"
    return when {
        last !in 'a'..'z' -> "items ($title)"
        last == 'y' && title.dropLast(1).lastOrNull() !in setOf('a', 'e', 'i', 'o', 'u') -> title.dropLast(1) + "ies"
        last == 's' || last == 'x' || title.endsWith("ch") || title.endsWith("sh") -> title + "es"
        else -> title + "s"
    }
}
