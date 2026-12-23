package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BridgeTest {
    private val signer = TestSigner()
    private var toolCode: suspend (ToolCall) -> JsonObject = { JsonObject(emptyMap()) }
    private val gateway = Gateway(InMemoryStore(), FakeFiles(), { toolCode(it) }, FakeClock())

    @Test
    fun `answers saves and reads`() = runTest {
        val bridge = ScreenBridge(gateway.openScreen(install().appId))
        val created = send(bridge, "records/create", """{"type":"note","data":{"text":"hi"}}""")
            .getValue("result").jsonObject
        assertEquals(1L, created["version"]!!.jsonPrimitive.long)
        val id = created["id"]!!.jsonPrimitive.content
        val read = send(bridge, "records/get", """{"id":"$id"}""").getValue("result").jsonObject
        assertEquals("hi", read["data"]!!.jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `answers bad messages with an error`() = runTest {
        val bridge = ScreenBridge(gateway.openScreen(install().appId))
        assertEquals(-32700, code(parse(bridge.onMessage("nope"))))
        assertEquals(-32700, code(parse(bridge.onMessage("[".repeat(100_000)))))
        assertEquals(-32700, code(parse(bridge.onMessage("\"" + "x".repeat(300_000) + "\""))))
        assertEquals(-32601, code(send(bridge, "gateway/confirm", "{}")))
        assertEquals(-32000, code(send(bridge, "records/create", """{"type":"note"}""")))
        assertEquals(-32000, code(send(bridge, "records/update", """{"id":"x","data":{}}""")))
        assertNull(bridge.onMessage("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
    }

    @Test
    fun `a tool call is sent once and accepts only its own answer`() = runTest {
        val app = install()
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        toolCode = { call ->
            assertNull(call.onMessage("""{"jsonrpc":"2.0","id":"guess","result":{"value":"early"}}"""))
            val sent = parse(call.onMessage(READY_TEXT))
            assertEquals("tools/call", sent["method"]!!.jsonPrimitive.content)
            assertNull(call.onMessage(READY_TEXT))
            assertNull(call.onMessage("""{"jsonrpc":"2.0","id":"guess","result":{"value":"wrong"}}"""))
            val id = sent["id"]!!.jsonPrimitive.content
            assertNull(call.onMessage("""{"jsonrpc":"2.0","id":"$id","result":{"value":"right"}}"""))
            call.awaitResult()
        }
        val outcome = gateway.callTool(app.appId, "read", JsonObject(emptyMap())) as ToolOutcome.Completed
        assertEquals(JsonPrimitive("right"), outcome.result["value"])
    }

    @Test
    fun `a result from one call cannot answer another`() = runTest {
        val app = install()
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        val tokens = mutableListOf<String>()
        toolCode = { call ->
            for (old in tokens) call.onMessage(result(old, "stale"))
            tokens += parse(call.onMessage(READY_TEXT))["id"]!!.jsonPrimitive.content
            for (old in tokens.dropLast(1)) call.onMessage(result(old, "stale"))
            call.onMessage(result(tokens.last(), "first"))
            call.onMessage(result(tokens.last(), "repeated"))
            call.awaitResult()
        }
        repeat(3) {
            val outcome = gateway.callTool(app.appId, "read", JsonObject(emptyMap())) as ToolOutcome.Completed
            assertEquals(JsonPrimitive("first"), outcome.result["value"])
        }
        assertEquals(3, tokens.distinct().size)
    }

    private fun result(token: String, value: String) =
        """{"jsonrpc":"2.0","id":"$token","result":{"value":"$value"}}"""

    private suspend fun install() = gateway.install(
        PackageReader(listOf(signer.publicKey))
            .read(TestPackage(manifestText()).build(signer).inputStream()),
    )

    private suspend fun send(bridge: ScreenBridge, method: String, params: String) =
        parse(bridge.onMessage("""{"jsonrpc":"2.0","id":7,"method":"$method","params":$params}"""))

    private fun parse(text: String?) = json.parseToJsonElement(text!!).jsonObject

    private fun code(reply: JsonObject) =
        reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt()

    private companion object {
        const val READY_TEXT = """{"jsonrpc":"2.0","method":"notifications/initialized"}"""
    }
}
