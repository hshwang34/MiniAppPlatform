package dev.miniapp.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What one request changed in one app, in the platform's words. */
data class SavedChanges(
    val appId: String,
    val appName: String,
    val changes: List<SavedChange>,
    /** Only after an undo: each item as it is saved now. [changes] is then what was taken back. */
    val now: List<ItemNow>? = null,
    /** True for an app that holds text from outside. Then an assistant gets all of this in its visible form, with a line that says so. */
    val fromOutside: Boolean = false,
) {
    /** For example "Deleted 3 Days from Mood Year". Deletions come first, because they matter most. */
    fun inWords(names: Boolean = true): String = changes.alike(names)
        .joinToString(". ") { "${it.kind.done} ${it.what} ${it.kind.place} ${visibleText(appName)}" }

    /** For the assistant, which gets the contents only while it may read the app. */
    fun forAssistant(mayRead: Boolean): JsonObject = told(mayRead).let {
        if (!fromOutside) it
        else JsonObject(
            mapOf("fromOutside" to JsonPrimitive(FROM_OUTSIDE)) +
                outsideText(it, Int.MAX_VALUE, lines = true) as JsonObject,
        )
    }

    private fun told(mayRead: Boolean): JsonObject = buildJsonObject {
        if (now != null) {
            // Never the contents that were taken back. The assistant would tell them as if they were still there.
            put("takenBack", inWords(names = mayRead))
            if (mayRead) put(
                "items",
                buildJsonArray {
                    for (item in now) addJsonObject {
                        put("type", item.typeTitle)
                        if (item.data == null) put("now", "not there any more") else put("now", item.data)
                    }
                },
            )
            return@buildJsonObject
        }
        put("summary", inWords(names = mayRead))
        if (mayRead) put(
            "items",
            buildJsonArray {
                for (change in changes) addJsonObject {
                    put("change", change.kind.name.lowercase())
                    put("type", change.typeTitle)
                    put("data", change.data)
                }
            },
        )
    }
}

/** @property data null if the item does not exist any more. */
data class ItemNow(val typeTitle: String, val data: JsonObject?)

/** @property what for example "3 Days" or "Entry “Tea”". */
internal data class Alike(val kind: ChangeKind, val what: String, val count: Int)

/** Changes of the same kind to the same type together, deletions first. */
internal fun List<SavedChange>.alike(names: Boolean): List<Alike> = groupBy { it.kind to it.typeTitle }
    .toSortedMap(compareByDescending<Pair<ChangeKind, String>> { it.first }.thenBy { it.second })
    .map { (of, all) ->
        val (kind, title) = of
        val name = all.singleOrNull()?.name?.takeIf { names }?.let { " ${quoted(it)}" }.orEmpty()
        Alike(kind, if (all.size == 1) title + name else "${all.size} ${several(title)}", all.size)
    }

private val ChangeKind.done get() = when (this) {
    ChangeKind.CREATE -> "Added"
    ChangeKind.UPDATE -> "Changed"
    ChangeKind.DELETE -> "Deleted"
}

private val ChangeKind.place get() = when (this) {
    ChangeKind.CREATE -> "to"
    ChangeKind.UPDATE -> "in"
    ChangeKind.DELETE -> "from"
}

/**
 * The words of the undo notice, for example "Deleted 3 Days" and "from Mood Year". Every kind of change is named,
 * so that a deletion can't hide behind others.
 */
data class NoticeWords(val title: String, val place: String, val deletes: Boolean)

/** @param mayName whether the names of items from one app may be shown. */
fun List<SavedChanges>.asNotice(undone: Boolean, mayName: (appId: String) -> Boolean): NoticeWords {
    val all = flatMap { it.changes.alike(mayName(it.appId)) }.sortedByDescending { it.kind }
    val apps = map { visibleText(it.appName) }.distinct().inOneLine()
    val title = all.joinToString(". ") {
        val verb = if (it.count == 1) "is" else "are"
        when {
            !undone -> "${it.kind.done} ${it.what}"
            it.kind == ChangeKind.DELETE -> "${it.what} $verb back"
            it.kind == ChangeKind.UPDATE -> "${it.what} $verb as before"
            else -> "${it.what} $verb gone again"
        }
    }
    val kinds = all.map { it.kind }.distinct()
    val place = if (undone) "in" else kinds.singleOrNull()?.place ?: "in"
    return NoticeWords(title, "$place $apps", deletes = !undone && ChangeKind.DELETE in kinds)
}

fun List<String>.inOneLine(): String = if (size < 2) joinToString() else dropLast(1).joinToString() + " and " + last()

/**
 * @property name how the person would recognise the item, made safe to show. Null when nothing in it helps.
 * @property data as it is now, or as it was if the item is deleted.
 */
data class SavedChange(val kind: ChangeKind, val typeTitle: String, val name: String?, val data: JsonObject)

internal fun RecordChange.saved(types: List<DataType>) = SavedChange(
    kind,
    visibleText(typeTitle),
    name(types.find { it.name == type }),
    (after ?: before)?.data ?: JsonObject(emptyMap()),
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

/**
 * Saved text in a sentence of the platform. It can hold anything, so nothing in it may look like the end of the quote:
 * what follows would read as the platform's own words. One apostrophe stays, because names have them.
 */
fun quoted(text: String): String = "“" + text.replace(quoteMarks, "’") + "”"

private const val DOUBLE = "\"“”„‟″‴⁗‶〝〞〟〃＂❝❞🙶🙷🙸ʺˮ˝״⹂"
private const val SINGLE = "'‘’‚‛′‵`´ʹʼ＇❛❜"
private val quoteMarks = Regex("[$SINGLE]*[$DOUBLE][$SINGLE$DOUBLE]*|[$SINGLE]{2,}")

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
