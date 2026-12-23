package dev.miniapp.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class ValueKind { TEXT, NUMBER, YES_OR_NO, LIST, GROUP, NOTHING }

/** [text] is safe to show. The kind keeps the text `1` apart from the number 1. */
data class PreviewValue(val kind: ValueKind, val text: String)

/** One field of a proposed change. [before] or [after] is null when the field does not exist there. */
data class PreviewField(
    val name: String,
    val before: PreviewValue?,
    val after: PreviewValue?,
    val changed: Boolean,
) {
    internal val length get() = name.length + (before?.text?.length ?: 0) + (after?.text?.length ?: 0)
}

/** What the person is asked to confirm, made from what will be saved and not from what the tool says. */
data class ChangePreview(val kind: ChangeKind, val typeTitle: String, val fields: List<PreviewField>) {
    internal val length get() = fields.sumOf { it.length }
}

internal fun RecordChange.preview(type: DataType?): ChangePreview {
    val old = before?.data.orEmpty()
    val new = after?.data.orEmpty()
    val names = fieldNames(old.keys + new.keys, type)
    val fields = names.map { (key, name) ->
        val oldValue = old[key]
        val newValue = new[key]
        val (oldText, newText) = when {
            oldValue != null && newValue != null -> visiblePair(oldValue.plain(), newValue.plain())
            else -> oldValue?.plain()?.let(::visibleText) to newValue?.plain()?.let(::visibleText)
        }
        PreviewField(
            name = visibleText(name),
            before = oldValue?.let { PreviewValue(it.kind(), oldText!!) },
            after = newValue?.let { PreviewValue(it.kind(), newText!!) },
            changed = oldValue != newValue,
        )
    }
    return ChangePreview(kind, typeTitle, fields)
}

/** The app's title for each field. If two titles look the same, every field shows its key, which is unique. */
private fun fieldNames(keys: Set<String>, type: DataType?): Map<String, String> {
    val properties = (type?.schema?.get("properties") as? JsonObject).orEmpty()
    val names = keys.associateWith { key ->
        (properties[key] as? JsonObject)?.get("title").textOrNull()?.takeIf { looks(it).isNotBlank() } ?: key
    }
    return if (looksTwice(names.values)) keys.associateWith { it } else names
}

private fun JsonElement.plain() = (this as? JsonPrimitive)?.content ?: toString()

private fun JsonElement.kind() = when (this) {
    is JsonNull -> ValueKind.NOTHING
    is JsonObject -> ValueKind.GROUP
    is JsonArray -> ValueKind.LIST
    is JsonPrimitive -> when {
        isString -> ValueKind.TEXT
        content == "true" || content == "false" -> ValueKind.YES_OR_NO
        else -> ValueKind.NUMBER
    }
}
