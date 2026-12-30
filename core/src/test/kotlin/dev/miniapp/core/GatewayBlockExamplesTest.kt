package dev.miniapp.core

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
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

/**
 * The builder tries apps against its own small copy of the gateway. These examples keep the two alike for blocks,
 * own addresses and notifications, as [BridgeExamplesTest] does for saved items.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GatewayBlockExamplesTest {
    private val examples =
        json.parseToJsonElement(File("../builder/contract/block-examples.json").readText()).jsonObject

    @Test
    fun `the gateway answers the builder's examples for blocks`() {
        val sessions = examples.getValue("sessions").jsonArray.map { it.jsonObject }
        val problems = sessions.mapNotNull { session ->
            runCatching { run(session) }.exceptionOrNull()?.let { "${session.text("name")}: ${it.message}" }
        }
        assertEquals(emptyList<String>(), problems)
    }

    private fun run(session: JsonObject) = runTest {
        val phone = Phone(backgroundScope, now = examples.text("now"))
        val given = session["given"]?.jsonObject ?: JsonObject(emptyMap())
        val screen = session.text("as") == "screen"
        var access = (given["access"] ?: examples.getValue("access")).jsonArray
        // A tool needs the app's saved items to run at all. The examples ask for nothing there that depends on it.
        if (!screen && access.none { it.jsonObject.text("capability") == Manifest.RECORDS }) {
            access = JsonArray(access + json.parseToJsonElement(RECORDS))
        }
        val tools = "[${toolText("read", readOnly = true)},${toolText("add", readOnly = false)}]"
        val app = phone.installManifest(manifestText(access = access.toString(), tools = tools, formatVersion = 2))
        val web = mutableMapOf<String, JsonObject>()
        phone.broker.get = { url ->
            val answer = web[url]
            when {
                answer == null || answer["refusal"] != null -> Reply.Failed
                else -> Reply.Ok(answer.getValue("data"))
            }
        }
        suspend fun apply(values: JsonObject) {
            values["grants"]?.jsonObject?.forEach { (block, grant) ->
                val state = if (grant is JsonObject) grant.text("state") else grant.jsonPrimitive.content
                val operations = (grant as? JsonObject)?.get("operations")?.jsonArray?.map { it.jsonPrimitive.content }
                phone.gateway.setBlockAccess(
                    app.appId,
                    block,
                    on = state == "allowed",
                    operations = operations?.toSet(),
                )
            }
            values["standIns"]?.jsonObject?.forEach { (operation, case) ->
                phone.cases[operation] = case.jsonPrimitive.content
            }
            values["web"]?.jsonObject?.forEach { (url, answer) -> web[url] = answer.jsonObject }
            when (values["notifications"]?.jsonPrimitive?.content) {
                "off" -> phone.gateway.setNotifications(app.appId, on = false)
                "phone_off" -> phone.notifier.allowed = false
                null -> {}
                else -> phone.gateway.setNotifications(app.appId, on = true)
            }
        }
        apply(given)
        val exchanges = session.getValue("exchanges").jsonArray.map { it.jsonObject }
        if (screen) {
            exchange(phone, phone.open(app), exchanges, ::apply)
            return@runTest
        }
        phone.gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        // The gateway may turn a tool's error into a refusal, so a failed comparison is kept and thrown here.
        var result: Result<Unit>? = null
        phone.toolCode = { call ->
            result = runCatching {
                exchanges.forEachIndexed { i, exchange ->
                    compare(exchange, send(call, exchange, i), "exchange $i", mutableMapOf())
                }
            }
            JsonObject(emptyMap())
        }
        phone.gateway.callTool(
            app.appId,
            if (session.text("as") == "readOnlyTool") "read" else "add",
            JsonObject(emptyMap()),
        )
        assertNotNull("The tool ran", result)
        result!!.getOrThrow()
    }

    private suspend fun TestScope.exchange(
        phone: Phone,
        page: Page,
        exchanges: List<JsonObject>,
        apply: suspend (JsonObject) -> Unit,
    ) {
        val names = mutableMapOf<String, JsonElement>()
        exchanges.forEachIndexed { i, exchange ->
            val place = "exchange $i"
            when {
                "send" in exchange -> {
                    val send = fill(exchange.getValue("send"), names).jsonObject
                    val answer = page.send(send.text("method"), (send["params"] ?: JsonObject(emptyMap())).toString())
                    compare(exchange, answer, place, names)
                }
                "person" in exchange -> {
                    assertNotNull("$place: a question is open", phone.asker.question)
                    val operations = exchange["operations"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet()
                    phone.asker.answer(Answer(exchange.text("person") == "allow", operations))
                }
                "change" in exchange -> apply(exchange.getValue("change").jsonObject)
                "wait" in exchange -> phone.clock.advance(
                    exchange.getValue("wait").jsonPrimitive.content.toLong() * 1000,
                )
            }
            runCurrent()
            // Every late message, and no other.
            val later = page.later()
            val wanted = exchange["later"]?.jsonArray.orEmpty().map { it.jsonObject }
            assertEquals("$place: $later", wanted.size, later.size)
            wanted.zip(later).forEach { (want, got) ->
                assertEquals(place, Calls.ANSWER, got.method)
                match(want.getValue("ticket"), JsonPrimitive(got.ticket), "$place ticket", names)
                val error = want["error"]?.jsonObject
                if (error != null) {
                    assertEquals("$place $got", error["code"], got.error?.get("code"))
                    assertEquals("$place $got", error.text("reason"), got.reason)
                    assertEquals(
                        "$place $got",
                        error["retryAfterSeconds"]?.jsonPrimitive?.content?.toInt(),
                        got.retryAfterSeconds,
                    )
                } else {
                    match(want.getValue("result"), got.result, "$place $got", names)
                }
            }
        }
    }

    private suspend fun send(page: MessageHandler, exchange: JsonObject, i: Int): JsonObject {
        val message = JsonObject(
            exchange.getValue("send").jsonObject + mapOf("jsonrpc" to JsonPrimitive("2.0"), "id" to JsonPrimitive(i)),
        )
        return json.parseToJsonElement(page.onMessage(message.toString())!!).jsonObject
    }

    private fun compare(
        exchange: JsonObject,
        answer: JsonObject,
        place: String,
        names: MutableMap<String, JsonElement>,
    ) {
        val error = exchange["error"]?.jsonObject
        if (error != null) {
            assertEquals("$place $answer", error["code"], answer["error"]?.jsonObject?.get("code"))
            assertEquals("$place $answer", error.text("reason"), answer["error"]?.reason())
        } else {
            match(exchange.getValue("result"), answer["result"], "$place $answer", names)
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
}
