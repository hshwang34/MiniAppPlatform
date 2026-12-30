package dev.miniapp.phonemodel

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolCall
import dev.miniapp.harness.Prompt
import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * A model file in LiteRT-LM, on the processor. Everything is set as in phone-agent/eval/model_server.py, because the
 * measurements there only hold for these settings. Every prompt gets a new conversation.
 */
internal class LiteRtModel(
    private val file: File,
    private val prepared: File,
    private val newEngineForEachPrompt: Boolean,
) : Loaded {
    private var engine: Engine? = null

    /** The one that is answering. Guarded by this object, so that it is never stopped after it was closed. */
    private var talk: Conversation? = null

    init {
        engine = open()
    }

    private fun open(): Engine = native {
        // Prompts hold saved data, and the log is no place for that.
        Engine.setNativeMinLogSeverity(LogSeverity.ERROR)
        Engine(
            EngineConfig(
                file.path,
                Backend.CPU(threadCount = THREADS),
                maxNumTokens = TOKENS,
                cacheDir = prepared.path,
            ),
        ).also { it.initialize() }
    }

    override fun answer(prompt: Prompt): String {
        val engine = engine ?: open().also { engine = it }
        try {
            val talk = engine.createConversation(prompt.asConfig())
            synchronized(this) { this.talk = talk }
            try {
                val reply = talk.sendMessage(prompt.last.jsonObject.asMessage())
                return reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
            } finally {
                synchronized(this) {
                    this.talk = null
                    talk.close()
                }
            }
        } finally {
            if (newEngineForEachPrompt) close()
        }
    }

    override fun stop() = synchronized(this) { talk?.cancelProcess() ?: Unit }

    override fun close() {
        engine?.close()
        engine = null
    }

    companion object {
        private const val THREADS = 4
        private const val TOKENS = 4_096
        private const val ANSWER_TOKENS = 512
        private const val THINKING_TOKENS = 128

        internal fun Prompt.asConfig(): ConversationConfig {
            val thinking = if (think) THINKING_TOKENS else 0
            return ConversationConfig(
                systemInstruction = Contents.of(system),
                initialMessages = messages.map { it.jsonObject.asMessage() },
                // Not as the library's own tools: it would then read the calls itself, and the harness reads the raw text.
                extraContext = mapOf(
                    "tools" to tools.map { mapOf("type" to "function", "function" to it.asValue()) },
                ),
                automaticToolCalling = false,
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0, seed = 1),
                thinkingConfig = ThinkingConfig(think, if (think) thinking else -1),
                maxOutputToken = ANSWER_TOKENS + 2 * thinking,
            )
        }

        internal fun JsonObject.asMessage(): Message = when (val role = getValue("role").jsonPrimitive.content) {
            "user" -> Message.user(contents())
            "assistant" -> Message.model(
                contents(),
                (this["tool_calls"] as? JsonArray).orEmpty().map {
                    val call = it.jsonObject.getValue("function").jsonObject
                    @Suppress("UNCHECKED_CAST")
                    ToolCall(
                        call.getValue("name").jsonPrimitive.content,
                        call.getValue("arguments").asValue() as Map<String, Any?>,
                    )
                },
                emptyMap(),
            )
            "tool" -> Message.tool(contents())
            else -> throw IllegalArgumentException("Unknown role: $role")
        }

        /** The model's template writes a plain text and a list with one text the same way. */
        private fun JsonObject.contents(): Contents = when (val content = this["content"]) {
            null -> Contents.of(emptyList())
            is JsonPrimitive -> Contents.of(content.content)
            else -> Contents.of(
                content.jsonArray.map { it.jsonObject }.map { part ->
                    when (val type = part.getValue("type").jsonPrimitive.content) {
                        "text" -> Content.Text(part.getValue("text").jsonPrimitive.content)
                        "tool_response" ->
                            Content.ToolResponse(
                                part.getValue("name").jsonPrimitive.content,
                                part.getValue("response").asValue(),
                            )
                        else -> throw IllegalArgumentException("Unknown content: $type")
                    }
                },
            )
        }

        /** As the maps, lists and values that the library takes, in the same order. */
        internal fun JsonElement.asValue(): Any? = when (this) {
            is JsonObject -> mapValues { it.value.asValue() }
            is JsonArray -> map { it.asValue() }
            JsonNull -> null
            is JsonPrimitive -> if (isString) content else booleanOrNull ?: longOrNull ?: doubleOrNull ?: content
        }
    }
}

/** The native code is only there for 64-bit processors. Without it this is a failure like any other, and not a crash. */
internal inline fun <T> native(block: () -> T): T = try {
    block()
} catch (e: LinkageError) {
    throw IllegalStateException("The model can't run on this processor.", e)
}
