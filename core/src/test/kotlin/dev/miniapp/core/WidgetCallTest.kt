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
    private fun label(said: String?) = WidgetFacts.label(said, WidgetFacts.LONGEST_LABEL)
    private fun reason(reply: String?) = Json.parseToJsonElement(reply!!).jsonObject["error"]!!.reason()

    @Test
    fun `a widget reads its app's items and can't save or reach anything else`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, WEATHER, WEB)
        phone.open(app).result("records/create", """{"type":"note","data":{"text":"milk"}}""")
        val widget = WidgetCall(phone.gateway.openTile(app.appId))

        assertTrue("milk" in widget.onMessage(ask("records/list", """{"type":"note"}""")).orEmpty())
        assertEquals(
            "TOOL_READ_ONLY",
            reason(widget.onMessage(ask("records/create", """{"type":"note","data":{"text":"x"}}"""))),
        )
        assertEquals(
            "TOOL_READ_ONLY",
            reason(widget.onMessage(ask("records/delete", """{"id":"a","expectedVersion":1}"""))),
        )
        for (method in listOf("blocks/call", "web/get", "notifications/set", "access/list")) {
            assertEquals(method, "NEEDS_SCREEN", reason(widget.onMessage(ask(method, "{}"))))
        }
        assertEquals(
            1,
            phone.open(app).result("records/list", """{"type":"note"}""").getValue("records").let {
                (it as kotlinx.serialization.json.JsonArray).size
            },
        )
    }

    @Test
    fun `the first report counts and gets no reply`() = runTest {
        val phone = Phone(backgroundScope)
        val widget = WidgetCall(phone.gateway.openTile(phone.install(RECORDS).appId))

        assertNull(widget.onMessage(drawn("""{"label":"3 notes"}""")))
        assertNull(widget.onMessage(drawn("""{"label":"something else"}""")))
        assertNull(widget.onMessage("""{"jsonrpc":"2.0","id":4,"method":"widget/drawn","params":{"failed":true}}"""))

        assertEquals(WidgetCall.Said(WidgetFacts("3 notes"), failed = false), widget.awaitDrawn())
    }

    @Test
    fun `a widget that says it failed has no words`() = runTest {
        val phone = Phone(backgroundScope)
        val widget = WidgetCall(phone.gateway.openTile(phone.install(RECORDS).appId))

        widget.onMessage(drawn("""{"failed":true,"label":"ignore me"}"""))

        assertEquals(WidgetCall.Said(WidgetFacts(), failed = true), widget.awaitDrawn())
    }

    @Test
    fun `a report without words or with the wrong kind of them still counts as drawn`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        for (params in listOf("{}", """{"label":7}""", """{"label":null}""", """{"failed":"true"}""", "[]")) {
            val widget = WidgetCall(phone.gateway.openTile(app.appId))
            widget.onMessage(drawn(params))
            assertEquals(params, WidgetCall.Said(WidgetFacts(), failed = false), widget.awaitDrawn())
        }
    }

    @Test
    fun `the words are cut to 200 characters, never through one, and nothing in them is hidden`() {
        assertEquals(200, label("x".repeat(5_000_000)).length)
        // A face is two characters long. One that starts at the last place goes whole.
        assertEquals("x".repeat(199), label("x".repeat(199) + "\uD83D\uDE00"))
        val hidden = label("Pay\u202Enow\u200B")
        assertFalse('\u202E' in hidden || '\u200B' in hidden)
        assertTrue("⟦U+202E⟧" in hidden)
        assertEquals("one two", label("  one two\n"))
        assertEquals("", label(null))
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

    private val pressed = ask("widget/pressed", "{}")
    private fun make(text: String) = ask("records/create", """{"type":"note","data":{"text":"$text"}}""")
    private suspend fun Phone.notes(app: InstalledApp) = (
        open(app).result("records/list", """{"type":"note"}""").getValue("records")
            as kotlinx.serialization.json.JsonArray
        ).size
    private suspend fun Phone.press(app: InstalledApp): WidgetCall {
        val session = gateway.openPress(app.appId)
        return WidgetCall(session) { gateway.savePress(session) }
    }

    @Test
    fun `a press saves everything at once, as one change by the person that can be undone`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        val widget = phone.press(app)

        widget.onMessage(make("milk"))
        widget.onMessage(make("bread"))
        assertEquals("nothing is saved before the app's code is done", 0, phone.notes(app))
        assertFalse(widget.pressed.isCompleted)
        widget.onMessage(pressed)

        assertEquals(Pressed.SAVED, widget.pressed.await())
        assertEquals(2, phone.notes(app))
        assertTrue(
            "it draws what is saved now",
            "bread" in widget.onMessage(ask("records/list", """{"type":"note"}""")).orEmpty(),
        )
        val receipt = phone.gateway.activity(app.appId).single()
        assertEquals(Actor.TOUCH, receipt.actor)
        phone.gateway.undo(receipt.changeId)
        assertEquals(0, phone.notes(app))
    }

    @Test
    fun `a press works while the assistant may neither read nor change the app`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        phone.gateway.setAssistantAccess(app.appId, AssistantAccess(read = false, change = false))
        val widget = phone.press(app)
        widget.onMessage(make("milk"))
        widget.onMessage(pressed)
        assertEquals(Pressed.SAVED, widget.pressed.await())
        assertEquals(1, phone.notes(app))
    }

    @Test
    fun `after a press nothing more can be saved, and it counts once`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        val widget = phone.press(app)
        widget.onMessage(make("milk"))
        widget.onMessage(pressed)

        assertEquals("TOOL_READ_ONLY", reason(widget.onMessage(make("late"))))
        assertEquals("TOOL_READ_ONLY", reason(widget.onMessage(pressed)))
        assertEquals(1, phone.notes(app))
    }

    @Test
    fun `a press that fails, changes nothing or never ends saves nothing`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)

        val failed = phone.press(app)
        failed.onMessage(make("milk"))
        failed.onMessage(ask("widget/pressed", """{"failed":true}"""))
        assertEquals(Pressed.FAILED, failed.pressed.await())

        val nothing = phone.press(app)
        nothing.onMessage(pressed)
        assertEquals(Pressed.NOTHING, nothing.pressed.await())

        phone.press(app).onMessage(make("milk"))
        assertEquals(0, phone.notes(app))
        assertTrue(phone.gateway.activity(app.appId).isEmpty())
    }

    @Test
    fun `an item that changed in the meantime is not written over`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        val id = phone.open(app).result("records/create", """{"type":"note","data":{"text":"milk"}}""").text("id")
        val change = """{"id":"$id","expectedVersion":1,"data":{"text":"%s"}}"""
        val widget = phone.press(app)
        widget.onMessage(ask("records/update", change.format("from the widget")))
        phone.open(app).result("records/update", change.format("from the app"))

        assertEquals("RECORD_CHANGED", reason(widget.onMessage(pressed)))
        assertEquals(Pressed.FAILED, widget.pressed.await())
        assertTrue("from the app" in widget.onMessage(ask("records/list", """{"type":"note"}""")).orEmpty())
    }

    @Test
    fun `a page that nobody pressed can't say that someone did`() = runTest {
        val phone = Phone(backgroundScope)
        val widget = WidgetCall(phone.gateway.openTile(phone.install(RECORDS).appId))
        assertEquals("TOOL_READ_ONLY", reason(widget.onMessage(pressed)))
        assertFalse(widget.pressed.isCompleted)
    }

    @Test
    fun `a press reaches nothing outside the app`() = runTest {
        val phone = Phone(backgroundScope)
        val widget = phone.press(phone.install(RECORDS, WEATHER, WEB))
        for (method in listOf("blocks/call", "web/get", "notifications/set", "access/list")) {
            assertEquals(method, "NEEDS_SCREEN", reason(widget.onMessage(ask(method, "{}"))))
        }
    }

    @Test
    fun `an app that hears about its data hears about a press`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS)
        val version = phone.gateway.version.value
        val stamp = phone.gateway.tileStamp(app.appId)
        val widget = phone.press(app)
        widget.onMessage(make("milk"))
        widget.onMessage(pressed)
        assertNotEquals(version, phone.gateway.version.value)
        assertNotEquals(stamp, phone.gateway.tileStamp(app.appId))
    }

    @Test
    fun `buttons and pieces are cut to what can be true and stay the same when kept`() {
        fun read(params: String) = WidgetFacts.read(Json.parseToJsonElement(params).jsonObject)
        fun button(name: String, more: String = "") =
            """{"name":"$name","label":"Add $name","left":0.5,"top":0.5,"width":0.9,"height":0.25$more}"""
        val facts =
            read(
                """{"label":"3","buttons":[${button("a", ""","round":7""")},${button("a")},{"name":"b"},7,${button(
                    "late",
                )}],"pieces":[{"left":0,"top":-1,"width":2,"height":0.5,"round":1},{"left":0,"top":0,"width":0,"height":1},{"left":"0"}]}""",
            )
        assertEquals(listOf(WidgetButton("a", "Add a", 0.5f, 0.5f, 0.5f, 0.25f, 1f)), facts.buttons)
        assertEquals(listOf(WidgetPiece(0f, 0f, 1f, 0.5f, 1f)), facts.pieces)
        assertEquals(facts, WidgetFacts.parse(facts.encode()))
        assertEquals(
            "a label that looks like JSON",
            WidgetFacts("{\"x\":1}"),
            WidgetFacts.parse(WidgetFacts("{\"x\":1}").encode()),
        )
        assertNull(WidgetFacts.parse("3 notes"))
        assertTrue(
            read("""{"buttons":[{"name":"a","label":" ","left":0,"top":0,"width":1,"height":1}]}""").buttons.isEmpty(),
        )
    }
}
