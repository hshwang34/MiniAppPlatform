package dev.miniapp.core

import kotlinx.serialization.json.JsonObject

/**
 * Two items that would share the values that [DataType.unique] names.
 *
 * @property saved the item that is in the way, or null when the same tool call made it.
 */
internal class Duplicate(private val type: DataType, private val saved: Record?) {
    val reason: String
        get() {
            val fields = type.unique.map { visibleText(type.properties[it]?.get("title").textOrNull() ?: it) }
            return "Another ${type.title} already has the same ${fields.joinToString(" and ")}."
        }

    /** @param mayRead whether the assistant may know that this item exists. */
    fun refusal(mayRead: Boolean): Refusal {
        val message = "$reason Nothing was saved."
        val which =
            saved?.let { " It is the item ${it.id}, version ${it.version}. Offer to change that one." }.orEmpty()
        return Refusal(
            RefusalCode.ITEM_EXISTS,
            message,
            forAssistant = if (mayRead) message + which else Refusal.NOT_SAVED,
        )
    }
}

/**
 * Looks for a duplicate that [changes], taken together, would make. Only items that are new or get other values
 * count, so duplicates from before an update added the rule can still be edited one by one.
 *
 * It reads every item of the type, like a search. It can run before or after the changes are written.
 */
internal suspend fun ReadTransaction.findDuplicate(
    appId: String,
    types: List<DataType>,
    changes: List<RecordChange>,
): Duplicate? {
    for ((name, ofType) in changes.groupBy { it.type }) {
        val type = types.find { it.name == name }?.takeIf { it.unique.isNotEmpty() } ?: continue
        val taken = ofType.filter { type.key(it.after) != null && type.key(it.after) != type.key(it.before) }
            .map { type.key(it.after) }.toSet()
        if (taken.isEmpty()) continue
        val made = ofType.mapNotNull { type.key(it.after) }
        if (taken.any { key -> made.count { it == key } > 1 }) return Duplicate(type, saved = null)

        val changed = ofType.map { it.recordId }.toSet()
        var from = RecordPosition.START
        while (true) {
            val batch = records(appId, name, BATCH, from)
            batch.find { it.id !in changed && type.key(it.data) in taken }?.let { return Duplicate(type, it) }
            if (batch.size < BATCH) break
            from = batch.last().let { RecordPosition(it.createdAt, it.id) }
        }
    }
    return null
}

/** The same change backwards, as undo makes it. */
internal fun RecordChange.reversed() = copy(before = after, after = before)

private fun DataType.key(snapshot: Snapshot?): List<String>? = snapshot?.let { key(it.data) }

/** Null when a value is missing, which an item from an older version may have. */
private fun DataType.key(data: JsonObject): List<String>? = unique.map { data[it].textOrNull() ?: return null }

private const val BATCH = 500
