package dev.miniapp.harness

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** All that a model runtime needs, in the shape that LiteRT-LM takes. */
data class Prompt(val system: String, val messages: JsonArray, val tools: JsonArray, val last: JsonElement)

/** Runs the model file and returns its raw text. Every prompt starts from nothing, so no state is kept between them. */
fun interface Runtime {
    suspend fun generate(prompt: Prompt): String
}

/** Turns a request into a prompt, and the raw text of a model such as LFM3 into calls. */
class PromptedModel(private val runtime: Runtime, private val today: () -> String) : Model {
    override suspend fun reply(request: ModelRequest): ModelReply {
        val prompt = Prompts.of(request, today())
        return CallReader.read(runtime.generate(prompt), request.tools)
    }
}

object Prompts {
    /** The same words as in the measurements of 2026-12-23, so that runs can be compared. */
    val SYSTEM = """
        You help a person use the small apps on their phone, through tools. A tool's name starts with its app.
        - Call a tool when it does what the person asks, or when they tell you something new that an app keeps.
        - Fill in only what the person said, in their words. Never make up a value.
        - To change or delete something that is saved, call the find tool first.
        - If two apps fit, use the likelier one. If both fit equally well, ask which one.
        - If no tool does what they ask, don't call any. Say so in one short sentence.
        - If a needed value is missing, don't call a tool. Ask for it in one short question.
    """.trimIndent()

    fun of(request: ModelRequest, today: String): Prompt {
        val messages = request.talk.flatMap { it.asMessages() }.toMutableList()
        // The correction goes to the end, because a small model weighs the last words most.
        if (request.correction != null) {
            val said = request.talk.last()
            val note = "(Your last answer could not be used: ${request.correction})"
            if (said is Turn.Person) messages[messages.lastIndex] = message("user", "${said.said}\n\n$note")
            else messages += message("user", note)
        }
        return Prompt(
            system = (listOf(SYSTEM, today) + request.facts).joinToString("\n"),
            messages = JsonArray(messages.dropLast(1)),
            tools = JsonArray(request.tools.map { it.compact() }),
            last = messages.last(),
        )
    }

    private fun message(role: String, text: String) = buildJsonObject {
        put("role", role)
        put("content", text)
    }

    private fun Turn.asMessages(): List<JsonObject> = when (this) {
        is Turn.Person -> listOf(message("user", said))
        is Turn.Assistant -> listOf(message("assistant", said))
        is Turn.Used -> listOfNotNull(
            buildJsonObject {
                put("role", "assistant")
                putJsonArray("tool_calls") {
                    addJsonObject {
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", call.tool.forModel())
                            put("arguments", call.values)
                        }
                    }
                }
            },
            if (result == null) null else buildJsonObject {
                put("role", "tool")
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "tool_response")
                        put("name", call.tool.forModel())
                        put("response", result)
                    }
                }
            },
        )
    }

    /**
     * What the model needs of a tool and nothing else, because the whole prompt has to fit into 4,096 tokens. Of the
     * two filters for a text only the loose one stays: the exact one misses "Petra Lund" when the person says "Petra".
     */
    private fun AgentTool.compact(): JsonObject {
        val fields = (inputs["properties"] as? JsonObject).orEmpty()
        val isSearch = "_cursor" in fields
        val kept = if (!isSearch) fields else fields
            .filterKeys { it != "_cursor" && "$it-contains" !in fields }
            .mapValues { (name, field) ->
                val ranged = listOf("-contains", "-from", "-to").any { name.endsWith(it) }
                JsonObject((field as JsonObject).filterKeys { it != "title" && !(ranged && it == "description") })
            }
        val parameters = inputs.filterKeys { it in setOf("type", "properties", "required") }
            .mapValues { (key, value) -> if (key == "properties") JsonObject(kept) else value }
        return buildJsonObject {
            put("name", name.forModel())
            put("description", if (appName.isEmpty()) description else "$appName: $description")
            put("parameters", JsonObject(parameters))
        }
    }
}

private fun String.forModel() = replace("/", "__")

/**
 * Reads calls such as `<function=sip-count__add-drink><parameter=glasses>2</parameter></function>`. With half a
 * call the whole answer becomes one call without a name, which no check lets through.
 */
object CallReader {
    private val opening = Regex("""<function\b""")
    private val function = Regex("""<function(?:=|\s+name=)"?([^">\n]+)"?>(.*?)</function>""", RegexOption.DOT_MATCHES_ALL)
    private val parameter =
        Regex("""<param(?:eter)?(?:=|\s+name=)"?([^">\n]+)"?>(.*?)</param(?:eter)?>""", RegexOption.DOT_MATCHES_ALL)
    private val cdata = Regex("""^<!\[CDATA\[(.*)]]>$""", RegexOption.DOT_MATCHES_ALL)

    fun read(raw: String, tools: List<AgentTool>): ModelReply {
        // LFM3 sometimes writes its thinking into the reply. A call in there was only considered, so it never runs.
        val answer = raw.substringAfterLast("</think>").trim()
        if ("<think>" in answer) return UNUSABLE
        val matches = function.findAll(answer).toList()
        // Every call has to be complete, or none runs. Otherwise a cut-off call would disappear without a word.
        val complete = opening.findAll(answer).count() == matches.size && matches.none { opening.containsMatchIn(it.groupValues[2]) }
        if (!complete || matches.isEmpty() && "<tool_call" in answer) return UNUSABLE
        val calls = matches.map { match ->
            val name = match.groupValues[1].trim().replaceFirst("__", "/")
            val fields = tools.find { it.name == name }?.inputs?.get("properties") as? JsonObject
            Call(name, JsonObject(parameter.findAll(match.groupValues[2]).associate {
                val type = ((fields?.get(it.groupValues[1]) as? JsonObject)?.get("type") as? JsonPrimitive)?.content
                it.groupValues[1] to value(it.groupValues[2], type)
            }))
        }
        return ModelReply(if (calls.isEmpty()) answer else "", calls)
    }

    private val UNUSABLE = ModelReply("", listOf(Call("", JsonObject(emptyMap()))))

    private fun value(written: String, type: String?): JsonElement {
        val text = cdata.replace(written.trim(), "$1")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        if (type == null || type == "string") return JsonPrimitive(text)
        val parsed = try {
            Json.parseToJsonElement(if (type == "boolean") text.lowercase() else text)
        } catch (_: kotlinx.serialization.SerializationException) {
            null
        }
        // Without quotes any word would count as JSON here. A check then says what the value has to be.
        return parsed?.takeUnless { it is JsonPrimitive && !it.isString && !literal.matches(it.content) } ?: JsonPrimitive(text)
    }

    private val literal = Regex("""true|false|null|-?\d+(\.\d+)?([eE][+-]?\d+)?""")
}
