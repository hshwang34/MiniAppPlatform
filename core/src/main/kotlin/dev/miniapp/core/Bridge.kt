package dev.miniapp.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Receives text from one mini-app page and returns the reply to send, if any. */
interface MessageHandler {
    suspend fun onMessage(text: String): String?

    /** Messages to send to the page without being asked. */
    val outgoing: Flow<String> get() = emptyFlow()
}

/**
 * Answers the JSON-RPC 2.0 requests a mini-app sends to the platform.
 *
 * Nothing in a message can name an app: [session] alone decides whose data is used.
 */
class ScreenBridge(private val session: AppSession) : MessageHandler {

    override val outgoing: Flow<String> = session.changedElsewhere.map { RECORDS_CHANGED }

    override suspend fun onMessage(text: String): String? {
        val message = SafeJson.parseObject(text, MAX_MESSAGE_CHARS)
            ?: return error(JsonNull, PARSE_ERROR, "The message is not readable JSON or is too large.")
        return answer(message)
    }

    internal suspend fun answer(message: JsonObject): String? {
        val method = message.text("method") ?: return null
        // No id means a notification, which gets no reply.
        val id = (message["id"] as? JsonPrimitive)?.takeIf { it !is JsonNull } ?: return null
        return try {
            val result = run(method, message["params"] as? JsonObject ?: JsonObject(emptyMap()))
                ?: return error(id, METHOD_NOT_FOUND, "Unknown method.")
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("result", result)
            }.toString()
        } catch (e: Refusal) {
            error(id, REFUSED, e.message, e.code.name)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // For example a full disk. Details stay out of the reply.
            error(id, INTERNAL_ERROR, "The platform could not finish this request.")
        }
    }

    private suspend fun run(method: String, params: JsonObject): JsonElement? = when (method) {
        "records/list" -> session.reader.list(
            params.requireText("type"),
            params.number("limit")?.toInt() ?: 50,
            params["cursor"]?.takeIf { it !is JsonNull }?.let { params.requireText("cursor") },
        ).toJson()
        "records/get" -> session.reader.get(params.requireText("id")).toJson()
        "records/create" ->
            session.requireWriter().create(params.requireText("type"), params.requireObject("data")).toJson()
        "records/update" -> session.requireWriter().update(
            params.requireText("id"), params.requireNumber("expectedVersion"), params.requireObject("data"),
        ).toJson()
        "records/delete" ->
            session.requireWriter().delete(params.requireText("id"), params.requireNumber("expectedVersion")).toJson()
        else -> null
    }

    private fun RecordChange.toJson() = buildJsonObject {
        put("id", recordId)
        put("type", type)
        after?.let {
            put("version", it.version)
            put("createdAt", it.createdAt)
            put("data", it.data)
        }
    }

    private fun JsonObject.requireText(name: String) = text(name) ?: wrong(name, "text")
    private fun JsonObject.number(name: String) = (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    private fun JsonObject.requireNumber(name: String) = number(name) ?: wrong(name, "a whole number")
    private fun JsonObject.requireObject(name: String) = this[name] as? JsonObject ?: wrong(name, "an object")

    private fun wrong(name: String, expected: String): Nothing =
        refuse(RefusalCode.INVALID_INPUT, "\"$name\" must be $expected.")

    private fun error(id: JsonElement, code: Int, message: String, reason: String? = null) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putJsonObject("error") {
            put("code", code)
            put("message", message)
            if (reason != null) putJsonObject("data") { put("reason", reason) }
        }
    }.toString()

    companion object {
        const val MAX_MESSAGE_CHARS = 256 * 1024

        /** Tells the page to read its data again. */
        const val RECORDS_CHANGED = """{"jsonrpc":"2.0","method":"notifications/records/changed"}"""
        private const val PARSE_ERROR = -32700
        private const val METHOD_NOT_FOUND = -32601
        private const val INTERNAL_ERROR = -32603
        private const val REFUSED = -32000
    }
}

/**
 * One `tools/call` to a page. The call is sent once the page says it is ready, and until the page
 * answers it may use the platform through the same limited session.
 *
 * [token] is random, made for this call alone and accepted once, so a late, repeated or guessed
 * result can never answer another call.
 */
class ToolCall internal constructor(
    val session: AppSession,
    val tool: Tool,
    private val arguments: JsonObject,
    private val token: String,
) : MessageHandler {
    private val bridge = ScreenBridge(session)
    private val answer = CompletableDeferred<JsonObject>()
    private var sent = false

    suspend fun awaitResult(): JsonObject = answer.await()

    /** Ends the call early, for example when the page crashed. */
    fun fail(message: String) {
        answer.completeExceptionally(Refusal(RefusalCode.TOOL_FAILED, message))
    }

    override suspend fun onMessage(text: String): String? {
        val message = SafeJson.parseObject(text, ScreenBridge.MAX_MESSAGE_CHARS)
            ?: return bridge.onMessage(text)
        if (message.text("method") == READY) {
            if (sent) return null
            sent = true
            return buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", token)
                put("method", "tools/call")
                putJsonObject("params") {
                    put("name", tool.name)
                    put("arguments", arguments)
                }
            }.toString()
        }
        if ("method" !in message) {
            if (sent && message.text("id") == token) answer.complete(message.toToolResult())
            return null
        }
        return bridge.answer(message)
    }

    private fun JsonObject.toToolResult(): JsonObject = this["result"] as? JsonObject ?: buildJsonObject {
        put("isError", true)
        putJsonArray("content") {
            addJsonObject {
                put("type", "text")
                put("text", "The tool gave no result.")
            }
        }
    }

    companion object {
        /** Sent by the page when its tools can be called, as in MCP. */
        const val READY = "notifications/initialized"
    }
}

private fun Record.toJson() = buildJsonObject {
    put("id", id)
    put("type", type)
    put("version", version)
    put("createdAt", createdAt)
    put("updatedAt", updatedAt)
    put("data", data)
}

internal fun RecordPage.toJson() = buildJsonObject {
    putJsonArray("records") { records.forEach { add(it.toJson()) } }
    if (nextCursor != null) put("nextCursor", nextCursor)
    if (changed) put("changed", true)
}

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
