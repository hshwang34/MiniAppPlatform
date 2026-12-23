package dev.miniapp.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal val json = Json { explicitNulls = false }

/** Parses untrusted JSON. The depth limit protects the recursive code that later walks the tree. */
internal object SafeJson {
    private const val MAX_DEPTH = 32

    fun parseObject(text: String, maxChars: Int): JsonObject? {
        if (text.length > maxChars || tooDeep(text)) return null
        val element: JsonElement = try {
            json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            return null
        }
        return element as? JsonObject
    }

    private fun tooDeep(text: String): Boolean {
        var depth = 0
        var inString = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                if (c == '\\') i++ else if (c == '"') inString = false
            } else {
                when (c) {
                    '"' -> inString = true
                    '{', '[' -> if (++depth > MAX_DEPTH) return true
                    '}', ']' -> depth--
                }
            }
            i++
        }
        return false
    }
}
