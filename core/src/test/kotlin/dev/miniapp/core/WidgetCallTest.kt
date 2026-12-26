package dev.miniapp.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetCallTest {
    private fun ask(method: String, params: String) = """{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""
    private fun drawn(params: String) = """{"jsonrpc":"2.0","method":"widget/drawn","params":$params}"""
    private fun reason(reply: String?) = Json.parseToJsonElement(reply!!).jsonObject["error"]!!.reason()

    @Test
    fun `a widget reads its app's items and can't save or reach anything else`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEATHER, WEB)
        phone.open(app).result("records/create", """{"type":"note","data":{"text":"milk"}}""")
        val widget = WidgetCall(phone.gateway.openTile(app.appId))

        assertTrue("milk" in widget.onMessage(ask("records/list", """{"type":"note"}""")).orEmpty())
        assertEquals("TOOL_READ_ONLY", reason(widget.onMessage(ask("records/create", """{"type":"note","data":{"text":"x"}}"""))))
        assertEquals("TOOL_READ_ONLY", reason(widget.onMessage(ask("records/delete", """{"id":"a","expectedVersion":1}"""))))
        for (method in listOf("blocks/call", "web/get", "notifications/set", "access/list")) {
            assertEquals(method, "NEEDS_SCREEN", reason(widget.onMessage(ask(method, "{}"))))
        }
        assertEquals(1, phone.open(app).result("records/list", """{"type":"note"}""").getValue("records").let { (it as kotlinx.serialization.json.JsonArray).size })
    }

    @Test
    fun `the first report counts and gets no reply`() = runTest {
        val phone = Phone(backgroundScope)
        val widget = WidgetCall(phone.gateway.openTile(phone.install(RECORDS).appId))

        assertNull(widget.onMessage(drawn("""{"label":"3 notes"}""")))
        assertNull(widget.onMessage(drawn("""{"label":"something else"}""")))
        assertNull(widget.onMessage("""{"jsonrpc":"2.0","id":4,"method":"widget/drawn","params":{"failed":true}}"""))

        assertEquals(WidgetCall.Said("3 notes", failed = false), widget.awaitDrawn())
    }

    @Test
    fun `a widget that says it failed has no words`() = runTest {
        val phone = Phone(backgroundScope)
        val widget = WidgetCall(phone.gateway.openTile(phone.install(RECORDS).appId))

        widget.onMessage(drawn("""{"failed":true,"label":"ignore me"}"""))

        assertEquals(WidgetCall.Said("", failed = true), widget.awaitDrawn())
    }

    @Test
    fun `a report without words or with the wrong kind of them still counts as drawn`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        for (params in listOf("{}", """{"label":7}""", """{"label":null}""", """{"failed":"true"}""", "[]")) {
            val widget = WidgetCall(phone.gateway.openTile(app.appId))
            widget.onMessage(drawn(params))
            assertEquals(params, WidgetCall.Said("", failed = false), widget.awaitDrawn())
        }
    }

    @Test
    fun `the words are cut to 200 characters, never through one, and nothing in them is hidden`() {
        assertEquals(200, WidgetCall.label("x".repeat(5_000_000)).length)
        // A face is two characters long. One that starts at the last place goes whole.
        assertEquals("x".repeat(199), WidgetCall.label("x".repeat(199) + "\uD83D\uDE00"))
        val hidden = WidgetCall.label("Pay\u202Enow\u200B")
        assertFalse('\u202E' in hidden || '\u200B' in hidden)
        assertTrue("⟦U+202E⟧" in hidden)
        assertEquals("one two", WidgetCall.label("  one two\n"))
        assertEquals("", WidgetCall.label(null))
    }

    @Test
    fun `the stamp of a tile changes with every save in its app and with none in another`() = runTest {
        val phone = Phone(backgroundScope)
        val notes = phone.install(RECORDS)
        val other = phone.install(RECORDS, id = "dev.miniapp.other", name = "Other")
        val before = phone.gateway.tileStamp(notes.appId)
        val otherBefore = phone.gateway.tileStamp(other.appId)

        phone.open(notes).result("records/create", """{"type":"note","data":{"text":"milk"}}""")

        assertNotEquals(before, phone.gateway.tileStamp(notes.appId))
        assertEquals(otherBefore, phone.gateway.tileStamp(other.appId))
    }

    @Test
    fun `a removed app has no stamp`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        phone.gateway.remove(app.appId)
        try {
            phone.gateway.tileStamp(app.appId)
            throw AssertionError("Expected a refusal")
        } catch (_: Refusal) {
        }
    }
}
