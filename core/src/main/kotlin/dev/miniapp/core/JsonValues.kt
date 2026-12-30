package dev.miniapp.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Every number in its one plain form: a whole number without a point or an exponent, and any other as the shortest
 * text that reads back to the same value. So `2.0`, `2e0` and `2` are the same request.
 *
 * Read as a plain number and never worked out exactly: a text such as `1e-500000000` is small to send and would need
 * more memory than the phone has. A number that is too large to be held is refused.
 */
internal fun canonical(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> JsonObject(value.mapValues { canonical(it.value) })
    is JsonArray -> JsonArray(value.map(::canonical))
    is JsonPrimitive -> if (value.isString || value.content in NOT_NUMBERS) value else {
        val number = value.content.toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: refuse(RefusalCode.INVALID_INPUT, "One of the numbers is too large.")
        if (number == Math.rint(number) && Math.abs(number) < WHOLE_BELOW) JsonPrimitive(number.toLong())
        else JsonPrimitive(number)
    }
}

private val NOT_NUMBERS = setOf("true", "false", "null")

/** Up to here a whole number is held exactly. */
private const val WHOLE_BELOW = 9.0e15

/** True when [value] is nested more than [max] deep. It walks level by level, so it needs no stack itself. */
internal fun tooDeep(value: JsonElement, max: Int): Boolean {
    var level = listOf(value)
    var depth = 0
    while (level.isNotEmpty()) {
        if (++depth > max) return true
        level = level.flatMap {
            when (it) {
                is JsonObject -> it.values
                is JsonArray -> it
                else -> emptyList()
            }
        }
    }
    return false
}
