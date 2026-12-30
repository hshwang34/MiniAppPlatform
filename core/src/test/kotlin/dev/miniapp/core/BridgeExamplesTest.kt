package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The builder tries apps against its own small copy of the gateway. These examples keep the two alike. */
class BridgeExamplesTest {
    private val examples =
        json.parseToJsonElement(File("../builder/contract/bridge-examples.json").readText()).jsonObject

    @Test
    fun `the gateway answers the builder's examples`() {
        val sessions = examples.getValue("sessions").jsonArray.map { it.jsonObject }
        val problems = sessions.mapNotNull { session ->
            runCatching { run(session) }.exceptionOrNull()?.let { "${session.text("name")}: ${it.message}" }
        }
        assertEquals(emptyList<String>(), problems)
    }

    private fun run(session: JsonObject) = runTest {
        var toolCode: suspend (ToolCall) -> JsonObject = { error("Not expected") }
        val signer = TestSigner()
        val gateway = Gateway(InMemoryStore(), FakeFiles(), { toolCode(it) }, FakeClock())
        val app = gateway.install(
            PackageReader(listOf(signer.publicKey)).read(TestPackage(manifest()).build(signer).inputStream()),
        )
        val exchanges = session.getValue("exchanges").jsonArray.map { it.jsonObject }
        if (session.text("as") == "screen") {
            exchange(ScreenBridge(gateway.openScreen(app.appId)), exchanges)
            return@runTest
        }
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        // The gateway may turn a tool's error into a refusal, so a failed comparison is kept and thrown here.
        var result: Result<Unit>? = null
        toolCode = { call ->
            result = runCatching { exchange(call, exchanges) }
            JsonObject(emptyMap())
        }
        val tool = if (session.text("as") == "readOnlyTool") "read" else "add"
        gateway.callTool(app.appId, tool, JsonObject(emptyMap()))
        assertNotNull("The tool ran", result)
        result!!.getOrThrow()
    }

    private suspend fun exchange(page: MessageHandler, exchanges: List<JsonObject>) {
        val names = mutableMapOf<String, JsonElement>()
        exchanges.forEachIndexed { i, exchange ->
            val send = fill(exchange.getValue("send"), names) as JsonObject
            val message = JsonObject(send + mapOf("jsonrpc" to JsonPrimitive("2.0"), "id" to JsonPrimitive(i)))
            val answer = json.parseToJsonElement(page.onMessage(message.toString())!!).jsonObject
            val place = "exchange $i"
            assertEquals(place, JsonPrimitive(i), answer["id"])
            val error = exchange["error"]?.jsonObject
            if (error != null) {
                assertEquals("$place $answer", error["code"], answer["error"]?.jsonObject?.get("code"))
                assertEquals(place, error["reason"], answer["error"]!!.jsonObject["data"]?.jsonObject?.get("reason"))
            } else {
                match(exchange.getValue("result"), answer["result"], "$place $answer", names)
            }
        }
    }

    /** `*` accepts any value. `$name` keeps a value the first time and compares it afterwards. */
    private fun match(want: JsonElement, got: JsonElement?, place: String, names: MutableMap<String, JsonElement>) {
        assertNotNull(place, got)
        val name = want.name()
        when {
            want == JsonPrimitive("*") -> return
            name != null -> assertEquals(place, names.getOrPut(name) { got!! }, got)
            want is JsonArray -> {
                assertEquals(place, want.size, (got as JsonArray).size)
                want.zip(got).forEach { (w, g) -> match(w, g, place, names) }
            }
            want is JsonObject -> {
                assertEquals(place, want.keys, (got as JsonObject).keys)
                want.forEach { (key, value) -> match(value, got[key], "$place.$key", names) }
            }
            else -> assertEquals(place, want, got)
        }
    }

    private fun fill(value: JsonElement, names: Map<String, JsonElement>): JsonElement = when {
        value.name() != null -> names.getValue(value.name()!!)
        value is JsonArray -> JsonArray(value.map { fill(it, names) })
        value is JsonObject -> JsonObject(value.mapValues { fill(it.value, names) })
        else -> value
    }

    private fun JsonElement.name() =
        (this as? JsonPrimitive)?.takeIf { it.isString && it.content.startsWith("$") }?.content

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun manifest(): String {
        val base = json.parseToJsonElement(
            manifestText(tools = "[${toolText("read", readOnly = true)},${toolText("add", readOnly = false)}]"),
        ).jsonObject
        return JsonObject(base + ("dataTypes" to examples.getValue("dataTypes"))).toString()
    }
}
