package dev.miniapp.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class ToolInput(
    val name: String,
    val label: String,
    val type: String,
    val description: String?,
    val options: List<String>,
    val required: Boolean,
)

/** The inputs of a tool, in the order the app listed them. */
val Tool.inputs: List<ToolInput>
    get() {
        val required = (inputSchema["required"] as? JsonArray).orEmpty().mapNotNull { it.textOrNull() }
        return (inputSchema["properties"] as? JsonObject).orEmpty().map { (name, schema) ->
            schema as JsonObject
            ToolInput(
                name = name,
                label = schema["title"].textOrNull() ?: name,
                type = schema["type"].textOrNull().orEmpty(),
                description = schema["description"].textOrNull(),
                options = (schema["enum"] as? JsonArray).orEmpty().mapNotNull { it.textOrNull() },
                required = name in required,
            )
        }
    }

/** Turns typed text into tool arguments. Inputs left empty are left out. */
fun Tool.argumentsFrom(typed: Map<String, String>): JsonObject = JsonObject(
    inputs.mapNotNull { input ->
        val text = typed[input.name].orEmpty()
        if (text.isBlank()) null else input.name to input.parse(text)
    }.toMap(),
)

private fun ToolInput.parse(text: String): JsonElement {
    val value = when (type) {
        "string" -> JsonPrimitive(text)
        "integer" -> text.trim().toLongOrNull()?.let { JsonPrimitive(it) }
        // Whole numbers stay whole, so 45 is not saved as 45.0.
        "number" -> text.trim().toLongOrNull()?.let { JsonPrimitive(it) }
            ?: text.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.let { JsonPrimitive(it) }
        "boolean" -> text.trim().toBooleanStrictOrNull()?.let { JsonPrimitive(it) }
        else -> try {
            json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            null
        }
    }
    return value ?: refuse(RefusalCode.INVALID_INPUT, "\"$label\" must be ${expected()}.")
}

private fun ToolInput.expected() = when (type) {
    "integer" -> "a whole number"
    "number" -> "a number"
    "boolean" -> "true or false"
    else -> "JSON"
}

internal fun JsonElement?.textOrNull() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
