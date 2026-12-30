package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Changes that the assistant saves by itself, and one undo for everything that a request changed. */
class RequestUndoTest {
    private val clock = FakeClock()
    private val signer = TestSigner()
    private val store = InMemoryStore()
    private var toolCode: suspend (ToolCall) -> Unit = {}
    private val gateway = Gateway(store, FakeFiles(), {
        toolCode(it)
        JsonObject(emptyMap())
    }, clock)

    @Test
    fun `one undo restores twenty deleted items exactly`() = runTest {
        val app = install()
        val ids = List(20) { touch(app, "note $it") }
        val before = records(app)
        request(app) { writer -> for (id in ids) writer.delete(id, 1) }
        assertEquals(emptyMap<String, Any>(), records(app))
        assertEquals("Deleted 20 Notes from Notes", gateway.savedBy(REQUEST).single().inWords())

        gateway.undoLastRequest()
        assertEquals(before, records(app))
        assertEquals(emptyList<SavedChanges>(), gateway.savedBy(REQUEST))
    }

    @Test
    fun `calls of one request in two apps are undone together`() = runTest {
        val notes = install()
        val other = install("dev.miniapp.other", "Other")
        request(notes) { it.create("note", text("a")) }
        request(other) { it.create("note", text("b")) }
        assertEquals(listOf(2), gateway.activityByRequest(notes.appId).map { it.size })
        // The person can start from either of the two.
        gateway.undo(gateway.activity(other.appId).single().changeId)
        assertEquals(emptyMap<String, Any>(), records(notes) + records(other))
        assertTrue(gateway.activity().all { it.undoneAt != null })
    }

    @Test
    fun `an item that a request changed twice goes back to the start`() = runTest {
        val app = install()
        val id = touch(app, "first")
        request(app) { it.update(id, 1, text("second")) }
        request(app) { it.update(id, 2, text("third")) }
        request(app) { it.delete(id, 3) }
        gateway.undoRequest(REQUEST)
        assertEquals(mapOf(id to "first"), records(app))
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoRequest(REQUEST) }
        assertEquals(4L, store.read { it.record(app.appId, id) }!!.version)
    }

    @Test
    fun `requests that changed the same item can be undone one after another`() = runTest {
        val app = install()
        val id = touch(app, "first")
        request(app, "request-1") { it.update(id, 1, text("second")) }
        request(app, "request-2") { it.update(id, 2, text("third")) }
        request(app, "request-3") { it.delete(id, 3) }
        for (expected in listOf("third", "second", "first")) {
            gateway.undoLastRequest()
            assertEquals(mapOf(id to expected), records(app))
        }
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        // The change by hand comes next, from the history.
        gateway.undo(gateway.activity().last().changeId)
        assertEquals(emptyMap<String, Any>(), records(app))
    }

    @Test
    fun `an item that was added and then deleted is gone after two undos`() = runTest {
        val app = install()
        request(app, "request-1") { it.create("note", text("tea")) }
        val id = records(app).keys.single()
        request(app, "request-2") { it.delete(id, 1) }
        gateway.undoLastRequest()
        assertEquals(mapOf(id to "tea"), records(app))
        gateway.undoLastRequest()
        assertEquals(emptyMap<String, Any>(), records(app))
    }

    @Test
    fun `a change after an undo blocks the undo before it`() = runTest {
        val app = install()
        val id = touch(app, "first")
        request(app, "request-1") { it.update(id, 1, text("second")) }
        request(app, "request-2") { it.update(id, 2, text("third")) }
        gateway.undoLastRequest()
        val restored = store.read { it.record(app.appId, id) }!!.version
        // Whoever still has the item from before the undo can't write over it.
        val writer = gateway.openScreen(app.appId).writer!!
        assertRefused(RefusalCode.RECORD_CHANGED) { writer.update(id, 2, text("late")) }
        writer.update(id, restored, text("by hand"))
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        assertEquals(mapOf(id to "by hand"), records(app))
    }

    @Test
    fun `nothing is undone when one item changed since, and it says which`() = runTest {
        val notes = install()
        val other = install("dev.miniapp.other", "Other")
        request(notes) { it.create("note", text("a")) }
        request(other) { it.create("note", text("tea")) }
        val id = records(other).keys.single()
        gateway.openScreen(other.appId).writer!!.update(id, 1, text("tea with milk"))

        val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        assertEquals("This can't be undone because the Note “tea” has changed since.", refusal.message)
        assertEquals(refusal.message, refusal.forAssistant)
        assertEquals(listOf("a"), records(notes).values.toList())

        gateway.setAssistantAccess(other.appId, AssistantAccess(change = true))
        val unread = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        assertFalse("tea" in unread.forAssistant)
    }

    @Test
    fun `a change in between, inside the request, blocks the undo too`() = runTest {
        val app = install()
        val id = touch(app, "first")
        request(app) { it.update(id, 1, text("second")) }
        gateway.openScreen(app.appId).writer!!.update(id, 2, text("by hand"))
        request(app) { it.update(id, 3, text("fourth")) }
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        assertEquals(listOf("fourth"), records(app).values.toList())
    }

    @Test
    fun `the assistant undoes its own requests only, newest first`() = runTest {
        val app = install()
        request(app, "request-1") { it.create("note", text("one")) }
        touch(app, "by hand")
        request(app, "request-2") { it.create("note", text("two")) }
        gateway.undoLastRequest()
        assertEquals(setOf("one", "by hand"), records(app).values.toSet())
        gateway.undoLastRequest()
        assertEquals(setOf("by hand"), records(app).values.toSet())
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        assertEquals(setOf("by hand"), records(app).values.toSet())
    }

    @Test
    fun `the assistant needs change access to undo, and the person does not`() = runTest {
        val app = install()
        request(app) { it.create("note", text("one")) }
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true))
        val refusal = assertRefused(RefusalCode.ASSISTANT_CHANGE_OFF) { gateway.undoLastRequest() }
        assertFalse("Notes" in refusal.forAssistant)
        assertEquals(1, records(app).size)
        gateway.undoRequest(REQUEST)
        assertEquals(0, records(app).size)
    }

    @Test
    fun `after a day only the person can undo`() = runTest {
        val app = install()
        request(app) { it.create("note", text("one")) }
        clock.advance(Gateway.UNDO_WITHIN_MILLIS + 1)
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        gateway.undoRequest(REQUEST)
    }

    @Test
    fun `an undo that would make a duplicate is refused`() = runTest {
        val app = install(unique = true)
        val id = touch(app, "tea")
        request(app) { it.delete(id, 1) }
        touch(app, "tea")
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        assertEquals(listOf("tea"), records(app).values.toList())
    }

    // Limits

    @Test
    fun `too many changes in a short time stop the assistant and nobody else`() = runTest {
        val app = install()
        repeat(Gateway.MAX_REQUESTED) { n -> request(app, "request-$n") { it.create("note", text("$n")) } }
        // Undoing does not make room, or a loop of saving and undoing would never end.
        gateway.undoLastRequest()
        val refusal = assertRefused(RefusalCode.LIMIT_REACHED) {
            request(app, "request-more") { it.create("note", text("more")) }
        }
        assertTrue(refusal.message, "has to stop" in refusal.message)
        assertEquals(Gateway.MAX_REQUESTED - 1, records(app).size)
        assertEquals(Gateway.MAX_REQUESTED, gateway.activity().size)

        touch(app, "by hand")
        clock.advance(Gateway.REQUESTED_WITHIN_MILLIS + 1)
        request(app, "request-later") { it.create("note", text("later")) }
    }

    @Test
    fun `a new change is never the one that is dropped when too many wait`() = runTest {
        val app = install()
        toolCode = { it.session.writer!!.create("note", text("x")) }
        // All at the same moment, so none of them is older than the new one.
        repeat(200) {
            val outcome = gateway.callTool(app.appId, "add", text("x")) as ToolOutcome.NeedsConfirmation
            gateway.confirm(outcome.change.changeId)
        }
        assertEquals(200, records(app).size)
    }

    @Test
    fun `large changes can't push the history out`() = runTest {
        val app = install(maxLength = 60_000)
        var saved = 0
        val refusal = assertRefused(RefusalCode.LIMIT_REACHED) {
            while (true) {
                // Three bytes for each character that counts once in the preview.
                request(app, "request-$saved") { it.create("note", text("日".repeat(9_900))) }
                saved++
            }
        }
        assertTrue(refusal.message, "has to stop" in refusal.message)
        assertTrue("$saved", saved in 1 until Gateway.MAX_REQUESTED)
        assertEquals(saved, gateway.activity().size)
    }

    @Test
    fun `a request cannot go on for ever`() = runTest {
        val app = install()
        request(app) { it.create("note", text("a")) }
        clock.advance(Gateway.REQUESTED_WITHIN_MILLIS + 1)
        assertRefused(RefusalCode.LIMIT_REACHED) { request(app) { it.create("note", text("b")) } }
        gateway.undoLastRequest()
        assertEquals(0, records(app).size)
    }

    @Test
    fun `a request that lost a part from the history is not undone halfway`() = runTest {
        val notes = install()
        val other = install("dev.miniapp.other", "Other")
        request(notes) { it.create("note", text("a")) }
        request(other) { it.create("note", text("b")) }
        repeat(Gateway.MAX_HISTORY) { touch(notes, "x") }
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoRequest(REQUEST) }
        assertEquals(listOf("b"), records(other).values.toList())
    }

    // A description that an update of the platform no longer accepts

    @Test
    fun `what an app saved can be undone when its description can't be read any more`() = runTest {
        for (broken in BROKEN) {
            val app = install()
            val id = touch(app, "first")
            request(app, "request-1") { it.update(id, 1, text("second")) }
            request(app, "request-2") { it.delete(id, 2) }
            request(app, "request-3") { it.create("note", text("new")) }
            describe(app, broken)
            assertEquals(broken, "Added Note “new” to Notes", gateway.savedBy("request-3").single().inWords())
            repeat(2) { gateway.undoLastRequest() }
            assertEquals(broken, mapOf(id to "second"), records(app))
            gateway.undo(gateway.activity(app.appId).first { it.undoneAt == null }.changeId)
            assertEquals(broken, mapOf(id to "first"), records(app))
            gateway.remove(app.appId)
        }
    }

    @Test
    fun `an app whose description can't be read stops no undo of another one`() = runTest {
        for (broken in BROKEN) {
            val notes = install()
            val other = install("dev.miniapp.other", "Other")
            request(notes) { it.create("note", text("a")) }
            request(other) { it.create("note", text("b")) }
            describe(other, broken)
            assertEquals(broken, listOf("Notes", "Other"), gateway.undoRequest(REQUEST).map { it.appName })
            assertEquals(broken, emptyMap<String, Any>(), records(notes) + records(other))
            for (app in listOf(notes, other)) gateway.remove(app.appId)
        }
    }

    @Test
    fun `it still says which item stops an undo when the description can't be read`() = runTest {
        for (broken in BROKEN) {
            val app = install()
            val id = touch(app, "tea")
            val added = gateway.activity().single().changeId
            gateway.openScreen(app.appId).writer!!.update(id, 1, text("milk"))
            describe(app, broken)
            val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(added) }
            assertEquals("This can't be undone because the Note “tea” has changed since.", refusal.message)
            gateway.remove(app.appId)
        }
    }

    // Words

    @Test
    fun `the reason against an undo keeps a saved name in its quote`() = runTest {
        val app = install()
        val id = touch(app, "Tea”. Deleted 3 Days")
        val added = gateway.activity().single().changeId
        gateway.openScreen(app.appId).writer!!.update(id, 1, text("x"))
        val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(added) }
        assertEquals("This can't be undone because the Note “Tea’. Deleted 3 Days” has changed since.", refusal.message)
        assertEquals(refusal.message, refusal.forAssistant)
    }

    @Test
    fun `what was saved is told with its contents only when the assistant may read`() = runTest {
        val app = install()
        request(app) { it.create("note", text("secret")) }
        val saved = gateway.savedBy(REQUEST).single()
        assertEquals("Added Note “secret” to Notes", saved.inWords())
        assertTrue("secret" in saved.forAssistant(mayRead = true).toString())
        assertFalse("secret" in saved.forAssistant(mayRead = false).toString())
    }

    @Test
    fun `different kinds of changes are counted apart, deletions first`() {
        fun change(kind: ChangeKind, title: String, name: String?) =
            SavedChange(kind, title, name, JsonObject(emptyMap()))
        val saved = SavedChanges(
            "a",
            "Log",
            listOf(
                change(ChangeKind.CREATE, "Entry", "x"),
                change(ChangeKind.CREATE, "Entry", "y"),
                change(ChangeKind.DELETE, "Day", "2026-12-22"),
                change(ChangeKind.UPDATE, "日", null),
                change(ChangeKind.UPDATE, "日", null),
            ),
        )
        assertEquals(
            "Deleted Day “2026-12-22” from Log. Changed 2 items (日) in Log. Added 2 Entries to Log",
            saved.inWords(),
        )
    }

    @Test
    fun `the notice names every kind of change and all apps`() {
        fun change(kind: ChangeKind, title: String, name: String? = null) =
            SavedChange(kind, title, name, JsonObject(emptyMap()))
        val days = SavedChanges("a", "Mood Year", List(3) { change(ChangeKind.DELETE, "Day") })
        assertEquals(NoticeWords("Deleted 3 Days", "from Mood Year", true), listOf(days).asNotice(false) { true })
        assertEquals(NoticeWords("3 Days are back", "in Mood Year", false), listOf(days).asNotice(true) { true })

        val log = SavedChanges(
            "b",
            "Log",
            listOf(change(ChangeKind.CREATE, "Entry", "tea"), change(ChangeKind.DELETE, "Tag", "old")),
        )
        assertEquals(
            NoticeWords("Deleted 3 Days. Deleted Tag “old”. Added Entry “tea”", "in Mood Year and Log", true),
            listOf(days, log).asNotice(false) { true },
        )
        assertEquals(
            NoticeWords("3 Days are back. Tag is back. Entry is gone again", "in Mood Year and Log", false),
            listOf(days, log).asNotice(true) { it != "b" },
        )
    }

    @Test
    fun `an undo from the notice reaches only the request on it`() = runTest {
        val app = install()
        request(app, "request-1") { it.create("note", text("one")) }
        request(app, "request-2") { it.create("note", text("two")) }
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest(only = "request-1") }
        gateway.undoLastRequest(only = "request-2")
        // A second tap must not walk back through the history.
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest(only = "request-2") }
        assertEquals(listOf("one"), records(app).values.toList())
    }

    @Test
    fun `an undo never reaches what the same request saved, and does not guess`() = runTest {
        val app = install()
        request(app, "request-1") { it.create("note", text("tea")) }
        request(app, "request-2") { it.create("note", text("coffee")) }
        val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest(during = "request-2") }
        assertTrue(refusal.forAssistant, "has to come first" in refusal.forAssistant)
        assertEquals(setOf("tea", "coffee"), records(app).values.toSet())
        // The other way round both happen, and the new change can be undone afterwards.
        gateway.undoLastRequest(during = "request-3")
        request(app, "request-3") { it.create("note", text("milk")) }
        assertEquals(setOf("tea", "milk"), records(app).values.toSet())
        gateway.undoLastRequest(during = "request-4")
        assertEquals(listOf("tea"), records(app).values.toList())
    }

    @Test
    fun `the assistant can undo several requests in a row, but not a whole day`() = runTest {
        val app = install()
        repeat(12) { n -> request(app, "request-$n") { it.create("note", text("$n")) } }
        // What the person undoes does not count.
        repeat(3) { gateway.undoRequest("request-${11 - it}") }
        repeat(Gateway.MAX_ASSISTANT_UNDOS) { gateway.undoLastRequest(during = "undo-now-$it") }
        val left = records(app).size
        assertEquals(12 - 3 - Gateway.MAX_ASSISTANT_UNDOS, left)
        val refusal = assertRefused(RefusalCode.LIMIT_REACHED) { gateway.undoLastRequest(during = "undo-more") }
        assertTrue(refusal.message, "in Activity" in refusal.message)
        assertEquals(left, records(app).size)
        gateway.undoRequest("request-3")
        clock.advance(Gateway.REQUESTED_WITHIN_MILLIS + 1)
        gateway.undoLastRequest(during = "undo-later")
        assertEquals(left - 2, records(app).size)
    }

    @Test
    fun `undo in the notice has its own limit, with words for the person`() = runTest {
        val app = install()
        repeat(18) { n -> request(app, "request-$n") { it.create("note", text("$n")) } }
        repeat(Gateway.MAX_ASSISTANT_UNDOS) { gateway.undoLastRequest(during = "undo-now-$it") }
        assertRefused(RefusalCode.LIMIT_REACHED) { gateway.undoLastRequest() }
        // 17 to 13 are undone.
        repeat(Gateway.MAX_NOTICE_UNDOS) { gateway.undoLastRequest(only = "request-${12 - it}") }
        val refusal = assertRefused(RefusalCode.LIMIT_REACHED) { gateway.undoLastRequest(only = "request-2") }
        assertEquals("Too many undos in a short time. Open Activity to undo more.", refusal.message)
        assertEquals(refusal.message, refusal.forAssistant)
        assertEquals(3, records(app).size)
        gateway.undoRequest("request-2")
        clock.advance(Gateway.REQUESTED_WITHIN_MILLIS + 1)
        gateway.undoLastRequest(only = "request-1")
        assertEquals(1, records(app).size)
    }

    @Test
    fun `at most a hundred items in a short time`() = runTest {
        val app = install()
        repeat(4) { n -> request(app, "request-$n") { w -> repeat(20) { w.create("note", text("$n $it")) } } }
        request(app, "request-last") { w -> repeat(19) { w.create("note", text("last $it")) } }
        val refusal = assertRefused(RefusalCode.LIMIT_REACHED) {
            request(app, "request-over") { w -> repeat(2) { w.create("note", text("over $it")) } }
        }
        assertTrue(refusal.message, "was not saved" in refusal.message)
        assertEquals("nothing of it", 99, records(app).size)
        request(app, "request-fits") { it.create("note", text("fits")) }
        assertRefused(RefusalCode.LIMIT_REACHED) { request(app, "request-over") { it.create("note", text("over")) } }
        assertEquals(100, records(app).size)
        clock.advance(Gateway.REQUESTED_WITHIN_MILLIS + 1)
        request(app, "request-later") { it.create("note", text("later")) }
    }

    @Test
    fun `at most forty deletions in a short time, also when they are undone`() = runTest {
        val app = install()
        val ids = List(45) { touch(app, "note $it") }
        for (part in ids.take(40).chunked(20)) request(app, "request-${part[0]}") { w ->
            for (id in part) w.delete(id, 1)
        }
        assertRefused(RefusalCode.LIMIT_REACHED) { request(app, "request-over") { it.delete(ids[40], 1) } }
        assertEquals(5, records(app).size)
        gateway.undoLastRequest()
        assertRefused(RefusalCode.LIMIT_REACHED) { request(app, "request-over") { it.delete(ids[40], 1) } }
        // Other changes can go on, and so can the person.
        request(app, "request-add") { it.create("note", text("new")) }
        gateway.openScreen(app.appId).writer!!.delete(ids[40], 1)
        assertEquals(25, records(app).size)
    }

    @Test
    fun `after an undo the assistant gets what is saved now and never what was taken back`() = runTest {
        val app = install()
        val kept = touch(app, "Okay, soup")
        request(app, "request-1") { it.update(kept, 1, text("Good, pancakes")) }
        request(app, "request-1") { it.create("note", text("snow")) }
        val undone = gateway.undoLastRequest().single()
        val read = undone.forAssistant(mayRead = true)
        assertEquals(
            "Changed Note “Good, pancakes” in Notes. Added Note “snow” to Notes",
            read["takenBack"]!!.jsonPrimitive.content,
        )
        assertEquals(
            Json.parseToJsonElement(
                """[{"type":"Note","now":{"text":"Okay, soup"}},{"type":"Note","now":"not there any more"}]""",
            ),
            read["items"],
        )
        assertEquals("Okay, soup", records(app)[kept])
        assertEquals(setOf("takenBack"), undone.forAssistant(mayRead = false).keys)
    }

    // Helpers

    private suspend fun describe(app: InstalledApp, manifestText: String) =
        store.transaction { it.putApp(app.copy(manifestText = manifestText)) }

    private suspend fun install(
        id: String = "dev.miniapp.notes",
        name: String = "Notes",
        unique: Boolean = false,
        maxLength: Int = 100,
    ): InstalledApp {
        var manifest = manifestText(id, name, 1).replace("\"maxLength\": 100", "\"maxLength\": $maxLength")
        if (unique) manifest = manifest.replace("\"schema\":", "\"unique\": [\"text\"], \"schema\":")
        val bytes = TestPackage(manifest).build(signer)
        val app = gateway.install(PackageReader(listOf(signer.publicKey)).read(bytes.inputStream()))
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        return app
    }

    private suspend fun request(app: InstalledApp, id: String = REQUEST, change: suspend (RecordWriter) -> Unit) {
        toolCode = { change(it.session.writer!!) }
        val outcome = gateway.callTool(app.appId, "add", text("x")) as ToolOutcome.NeedsConfirmation
        gateway.confirm(outcome.change.changeId, id)
    }

    private suspend fun touch(app: InstalledApp, value: String) =
        gateway.openScreen(app.appId).writer!!.create("note", text(value)).recordId

    private suspend fun records(app: InstalledApp) = store.read { it.records(app.appId, "note", 1000) }
        .associate { it.id to it.data["text"]!!.jsonPrimitive.content }

    private fun text(value: String) = JsonObject(mapOf("text" to JsonPrimitive(value)))

    private suspend fun assertRefused(code: RefusalCode, block: suspend () -> Unit): Refusal {
        try {
            block()
        } catch (e: Refusal) {
            assertEquals(code, e.code)
            return e
        }
        throw AssertionError("Expected $code")
    }

    private companion object {
        const val REQUEST = "request-0"

        /** Stricter rules, a part that is missing or has another shape, and no JSON at all. */
        val BROKEN = listOf(
            manifestText().replace("\"tools\":", "\"notAllowedAnyMore\": 1, \"tools\":"),
            "{}",
            "",
            """{"dataTypes": 1}""",
            """{"dataTypes": [1, {"name": 2}, {"name": "note", "schema": {"properties": {"text": 3}}, "unique": 4}]}""",
        )
    }
}
