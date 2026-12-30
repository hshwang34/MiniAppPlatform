package dev.miniapp.phonemodel

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.litertlm.Message
import dev.miniapp.harness.AgentTool
import dev.miniapp.harness.Call
import dev.miniapp.harness.ModelRequest
import dev.miniapp.harness.Prompts
import dev.miniapp.harness.Turn
import dev.miniapp.harness.search.Kind
import dev.miniapp.phonemodel.LiteRtModel.Companion.asConfig
import dev.miniapp.phonemodel.LiteRtModel.Companion.asMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the model gets on the phone is what phone-agent/eval/model_server.py gives it on a laptop. It needs no model file,
 * but a phone or an emulator, because the library's classes are too new for the Java that runs the unit tests.
 */
@RunWith(AndroidJUnit4::class)
class LiteRtModelTest {
    private val found =
        """{"found":1,"items":[{"_id":1,"_version":3,"place":"Lake","km":5.5,"wet":false,"note":null}]}"""
    private val prompt = Prompts.of(
        ModelRequest(
            talk = listOf(
                Turn.Person("How far was the lake?"),
                Turn.Used(Call("walks/find-walk", json("""{"place-contains":"lake","_limit":3}""")), json(found)),
                Turn.Assistant("5.5 km."),
                Turn.Person("Make that six"),
            ),
            tools = listOf(
                AgentTool(
                    "walks/find-walk",
                    "Walks",
                    "Finds walks.",
                    json("""{"type":"object","properties":{"place":{"type":"string"}}}"""),
                    false,
                ),
            ),
            facts = emptyList(),
            correction = null,
            think = true,
        ),
        "Today is Wednesday.",
    )

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    /** What the library passes to its native code. */
    private fun Message.sent(): JsonObject {
        val method = javaClass.methods.single { it.name.startsWith("toJson") }
        return json(method.invoke(this)!!.toString())
    }

    /** The template of the model writes a text and a list with this one text in the same way. */
    private fun JsonObject.withTextAsList() = JsonObject(
        mapValues { (name, value) ->
            if (name != "content" || value !is JsonPrimitive) value
            else buildJsonArray {
                addJsonObject {
                    put("type", "text")
                    put("text", value)
                }
            }
        },
    )

    @Test fun theMessagesArriveAsTheHarnessWroteThem() {
        val wanted = (prompt.messages + prompt.last).map { it.jsonObject.withTextAsList() }
        assertEquals(
            listOf("user", "assistant", "tool", "assistant", "user"),
            wanted.map { (it["role"] as JsonPrimitive).content },
        )
        val config = prompt.asConfig()
        assertEquals(wanted, (config.initialMessages + prompt.last.jsonObject.asMessage()).map { it.sent() })
        assertEquals(
            prompt.system,
            (config.systemInstruction!!.contents.single() as com.google.ai.edge.litertlm.Content.Text).text,
        )
    }

    @Test fun theSettingsAreThoseOfTheMeasurements() {
        val config = prompt.asConfig()
        with(config.samplerConfig!!) { assertEquals(listOf<Any>(1, 0.0, 1), listOf(topK, temperature, seed)) }
        with(config.thinkingConfig!!) {
            assertEquals(listOf<Any>(true, 128), listOf(enableThinking, thinkingTokenBudget))
        }
        assertEquals(768, config.maxOutputToken)
        with(prompt.copy(think = false).asConfig()) {
            assertEquals(
                listOf<Any>(false, -1),
                listOf(thinkingConfig!!.enableThinking, thinkingConfig!!.thinkingTokenBudget),
            )
            assertEquals(512, maxOutputToken)
        }
        assertFalse(config.automaticToolCalling)
        assertTrue("the library must not read the calls itself", config.tools.isEmpty())
        val tools = com.google.gson.Gson().toJson(config.extraContext["tools"])
        assertEquals(
            JsonArray(prompt.tools.map { JsonObject(mapOf("type" to JsonPrimitive("function"), "function" to it)) })
                .toString(),
            tools,
        )
    }

    @Test fun requestsAndDocumentsGetTheWordsThatTheSearchModelWasTrainedWith() {
        assertEquals("query: tea", LiteRtEmbedder.marked("tea", Kind.QUERY))
        assertEquals("document: tea", LiteRtEmbedder.marked("tea", Kind.DOCUMENT))
    }
}
