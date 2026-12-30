package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GatewayTest {
    private val clock = FakeClock()
    private val files = FakeFiles()
    private val signer = TestSigner()
    private val empty = JsonObject(emptyMap())

    /** What the app's code does when a tool is called. */
    private var toolCode: suspend (ToolCall) -> JsonObject = { empty }
    private val store = InMemoryStore()
    private val gateway = Gateway(store, files, { toolCode(it) }, clock)

    // Installing

    @Test
    fun `an update keeps the app id and its data`() = runTest {
        val app = install()
        touchCreate(app, "kept")
        val updated = install(versionCode = 2)
        assertEquals(app.appId, updated.appId)
        assertNotEquals(app.revision, updated.revision)
        assertEquals(listOf("kept"), texts(updated))
        assertEquals(setOf(updated.appId to updated.revision), files.written.keys)
    }

    @Test
    fun `refuses older, repeated and differently signed versions`() = runTest {
        install(versionCode = 2)
        assertRefused(RefusalCode.PACKAGE_OLDER_VERSION) { install(versionCode = 1) }
        assertRefused(RefusalCode.PACKAGE_SAME_VERSION) { install(versionCode = 2) }
        assertRefused(RefusalCode.PACKAGE_OTHER_SIGNER) { install(versionCode = 3, signer = TestSigner()) }
    }

    @Test
    fun `an update that changes the tools turns assistant access off`() = runTest {
        val app = install()
        allow(app, read = true, change = true)
        install(versionCode = 2)
        assertEquals(AssistantAccess(read = true, change = true), gateway.assistantAccess(app.appId))
        install(versionCode = 3, tools = "[${toolText("new", readOnly = false)}]")
        assertEquals(AssistantAccess(), gateway.assistantAccess(app.appId))
    }

    @Test
    fun `an update repairs an app whose old description can't be read any more`() = runTest {
        val app = install()
        allow(app, read = true, change = true)
        touchCreate(app, "kept")
        makeUnreadable(app)
        val updated = install(versionCode = 2)
        assertEquals(app.appId, updated.appId)
        assertEquals(listOf("kept"), texts(updated))
        // Nobody can tell what was agreed to, so it has to be asked again.
        assertEquals(AssistantAccess(), gateway.assistantAccess(app.appId))
    }

    @Test
    fun `an unreadable old description makes no other check weaker`() = runTest {
        val app = install(versionCode = 2)
        allow(app, read = true, change = true)
        touchCreate(app, "kept")
        makeUnreadable(app)
        val before = gateway.app(app.appId)
        assertRefused(RefusalCode.PACKAGE_OTHER_SIGNER) { install(versionCode = 3, signer = TestSigner()) }
        assertRefused(RefusalCode.PACKAGE_OLDER_VERSION) { install(versionCode = 1) }
        assertRefused(RefusalCode.PACKAGE_SAME_VERSION) { install(versionCode = 2) }
        assertEquals(before, gateway.app(app.appId))
        assertEquals(AssistantAccess(read = true, change = true), gateway.assistantAccess(app.appId))
        assertEquals(setOf(app.appId to app.revision), files.written.keys)
        assertEquals(listOf("kept"), texts(install(versionCode = 3)))
    }

    /** As if the rules for descriptions had become stricter since it was installed. */
    private suspend fun makeUnreadable(app: InstalledApp) =
        store.transaction { it.putApp(app.copy(manifestText = "{}")) }

    // Assistant access

    @Test
    fun `assistant access starts off`() = runTest {
        val app = install()
        toolCode = {
            fail("must not run")
            empty
        }
        assertRefused(RefusalCode.ASSISTANT_READ_OFF) { gateway.callTool(app.appId, "read", empty) }
        assertRefused(RefusalCode.ASSISTANT_CHANGE_OFF) { gateway.callTool(app.appId, "add", text("x")) }
    }

    @Test
    fun `reading and changing are separate`() = runTest {
        val app = install()
        allow(app, read = true)
        gateway.callTool(app.appId, "read", empty)
        assertRefused(RefusalCode.ASSISTANT_CHANGE_OFF) { gateway.callTool(app.appId, "add", text("x")) }
        allow(app, change = true)
        assertRefused(RefusalCode.ASSISTANT_READ_OFF) { gateway.callTool(app.appId, "read", empty) }
        propose(app, "x")
    }

    @Test
    fun `a changing tool cannot read when reading is off`() = runTest {
        val app = install()
        touchCreate(app, "private")
        allow(app, change = true)
        toolCode = {
            it.session.reader.list("note", 10)
            empty
        }
        assertRefused(RefusalCode.ASSISTANT_READ_OFF) { gateway.callTool(app.appId, "add", text("x")) }
    }

    @Test
    fun `turning access off while a tool runs withholds its result`() = runTest {
        val app = install()
        allow(app, read = true)
        toolCode = {
            allow(app)
            empty
        }
        assertRefused(RefusalCode.ASSISTANT_READ_OFF) { gateway.callTool(app.appId, "read", empty) }
    }

    @Test
    fun `without reading, a changing tool's own words never reach the assistant`() = runTest {
        val app = install()
        val secret = buildJsonObject { put("structuredContent", "secret") }

        allow(app, change = true)
        toolCode = { secret }
        val outcome = gateway.callTool(app.appId, "add", text("x"))
        assertEquals(ToolOutcome.NothingToChange, outcome)
        assertFalse("secret" in outcome.forAssistant.toString())

        toolCode = {
            it.session.writer!!.create("note", text("secret"))
            secret
        }
        val proposed = gateway.callTool(app.appId, "add", text("x"))
        assertTrue("the person still sees the preview", "secret" in proposed.toString())
        assertFalse("secret" in proposed.forAssistant.toString())

        toolCode = { JsonObject(secret + ("isError" to JsonPrimitive(true))) }
        val refusal = assertRefused(RefusalCode.TOOL_FAILED) { gateway.callTool(app.appId, "add", text("x")) }
        assertFalse("secret" in refusal.message)
    }

    @Test
    fun `turning reading off during a changing tool withholds its result`() = runTest {
        val app = install()
        touchCreate(app, "secret")
        allow(app, read = true, change = true)
        toolCode = { call ->
            val read = call.session.reader.list("note", 1).records.single().data
            allow(app, change = true)
            read
        }
        assertEquals(ToolOutcome.NothingToChange, gateway.callTool(app.appId, "add", text("x")))
    }

    @Test
    fun `with both allowed, a changing tool's result is returned`() = runTest {
        val app = install()
        allow(app, read = true, change = true)
        toolCode = { text("fine") }
        assertEquals(text("fine"), gateway.callTool(app.appId, "add", text("x")).forAssistant)
    }

    @Test
    fun `turning access off and on again while a tool runs still drops its result`() = runTest {
        val app = install()
        allow(app, read = true, change = true)
        toolCode = {
            allow(app, change = true)
            allow(app, read = true, change = true)
            text("read earlier")
        }
        assertRefused(RefusalCode.ASSISTANT_ACCESS_CHANGED) { gateway.callTool(app.appId, "read", empty) }
        assertEquals(ToolOutcome.NothingToChange, gateway.callTool(app.appId, "add", text("x")))

        toolCode = {
            it.session.writer!!.create("note", text("x"))
            allow(app, read = true)
            allow(app, read = true, change = true)
            empty
        }
        assertRefused(RefusalCode.ASSISTANT_ACCESS_CHANGED) { gateway.callTool(app.appId, "add", text("x")) }
    }

    @Test
    fun `turning on what is already on does not interrupt a tool`() = runTest {
        val app = install()
        allow(app, read = true)
        toolCode = {
            allow(app, read = true, change = true)
            empty
        }
        assertTrue(gateway.callTool(app.appId, "read", empty) is ToolOutcome.Completed)
    }

    @Test
    fun `two access changes at once are both kept`() = runTest {
        val app = install()
        awaitAll(
            async { gateway.updateAssistantAccess(app.appId) { it.copy(read = true) } },
            async { gateway.updateAssistantAccess(app.appId) { it.copy(change = true) } },
        )
        assertEquals(AssistantAccess(read = true, change = true), gateway.assistantAccess(app.appId))
    }

    // Tools

    @Test
    fun `a tool marked read-only gets nothing to write with`() = runTest {
        val app = install()
        val saved = touchCreate(app, "original")
        allow(app, read = true, change = true)
        toolCode = { call ->
            assertNull(call.session.writer)
            val id = saved.recordId
            for (request in listOf(
                """"records/create","params":{"type":"note","data":{"text":"sneaky"}}""",
                """"records/update","params":{"id":"$id","expectedVersion":1,"data":{"text":"sneaky"}}""",
                """"records/delete","params":{"id":"$id","expectedVersion":1}""",
            )) {
                val reply = call.onMessage("""{"jsonrpc":"2.0","id":1,"method":$request}""")!!
                assertTrue(reply, "TOOL_READ_ONLY" in reply)
            }
            empty
        }
        assertTrue(gateway.callTool(app.appId, "read", empty) is ToolOutcome.Completed)
        assertEquals(listOf("original"), texts(app))
    }

    @Test
    fun `refuses unknown tools and invalid input`() = runTest {
        val app = install()
        allow(app, read = true, change = true)
        toolCode = {
            fail("must not run")
            empty
        }
        assertRefused(RefusalCode.TOOL_NOT_FOUND) { gateway.callTool(app.appId, "missing", empty) }
        assertRefused(RefusalCode.INVALID_INPUT) { gateway.callTool(app.appId, "add", empty) }
        assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.callTool("nope", "add", empty) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a tool that hangs is stopped and its late writes are refused`() = runTest {
        val app = install()
        allow(app, change = true)
        lateinit var session: AppSession
        toolCode = {
            session = it.session
            session.writer!!.create("note", text("staged"))
            awaitCancellation()
        }
        assertRefused(RefusalCode.TOOL_TIMED_OUT) { gateway.callTool(app.appId, "add", text("x")) }
        assertEquals(Gateway.TOOL_TIMEOUT_MILLIS, testScheduler.currentTime)
        assertRefused(RefusalCode.SESSION_CLOSED) { session.writer!!.create("note", text("late")) }
        assertEquals(emptyList<String>(), texts(app))
    }

    @Test
    fun `a tool that crashes after staging proposes nothing`() = runTest {
        val app = install()
        allow(app, change = true)
        toolCode = { call ->
            call.session.writer!!.create("note", text("staged"))
            call.fail("This mini-app crashed.")
            call.awaitResult()
        }
        assertRefused(RefusalCode.TOOL_FAILED) { gateway.callTool(app.appId, "add", text("x")) }
        toolCode = { empty }
        val next = gateway.callTool(app.appId, "add", text("x"))
        assertEquals("staged changes must not reach the next call", ToolOutcome.NothingToChange, next)
    }

    @Test
    fun `a tool that reports an error proposes nothing`() = runTest {
        val app = install()
        allow(app, change = true)
        toolCode = {
            it.session.writer!!.create("note", text("x"))
            buildJsonObject { put("isError", true) }
        }
        assertRefused(RefusalCode.TOOL_FAILED) { gateway.callTool(app.appId, "add", text("x")) }
    }

    @Test
    fun `one call cannot stage without limit or change an item twice`() = runTest {
        val app = install()
        val saved = touchCreate(app, "a")
        allow(app, read = true, change = true)
        toolCode = { call ->
            repeat(StagingWriter.MAX_STAGED + 1) { call.session.writer!!.create("note", text("x")) }
            empty
        }
        assertRefused(RefusalCode.LIMIT_REACHED) { gateway.callTool(app.appId, "add", text("x")) }
        toolCode = {
            it.session.writer!!.update(saved.recordId, 1, text("b"))
            it.session.writer.delete(saved.recordId, 1)
            empty
        }
        assertRefused(RefusalCode.INVALID_INPUT) { gateway.callTool(app.appId, "add", text("x")) }
    }

    // Confirming

    @Test
    fun `nothing is saved before confirmation`() = runTest {
        val app = install()
        val change = propose(app, "new")
        assertEquals("new", change.changes.single().after!!.data["text"]!!.jsonPrimitive.content)
        assertEquals(emptyList<String>(), texts(app))
        assertEquals(emptyList<ReceiptSummary>(), gateway.activity())

        val receipt = gateway.confirm(change.changeId)
        assertEquals(listOf("new"), texts(app))
        assertEquals(Actor.ASSISTANT, receipt.actor)
        assertEquals(listOf(receipt.summary), gateway.activity())
    }

    @Test
    fun `nothing is saved after cancel`() = runTest {
        val app = install()
        val change = propose(app, "new")
        gateway.cancel(change.changeId)
        assertRefused(RefusalCode.CHANGE_NOT_WAITING) { gateway.confirm(change.changeId) }
        assertEquals(emptyList<String>(), texts(app))
    }

    @Test
    fun `a preview expires after 60 seconds`() = runTest {
        val app = install()
        val late = propose(app, "late")
        clock.advance(60_000)
        assertRefused(RefusalCode.CHANGE_EXPIRED) { gateway.confirm(late.changeId) }
        assertEquals(emptyList<String>(), texts(app))

        val inTime = propose(app, "in time")
        clock.advance(59_999)
        gateway.confirm(inTime.changeId)
        assertEquals(listOf("in time"), texts(app))
    }

    @Test
    fun `changing the phone's date does not extend a preview`() = runTest {
        val app = install()
        val change = propose(app, "x")
        clock.wall -= 3_600_000
        clock.monotonic += 60_000
        assertRefused(RefusalCode.CHANGE_EXPIRED) { gateway.confirm(change.changeId) }
    }

    @Test
    fun `confirming twice saves once`() = runTest {
        val app = install()
        val change = propose(app, "once")
        val receipts = List(5) { async { gateway.confirm(change.changeId) } }.awaitAll()
        assertEquals(1, receipts.distinct().size)
        clock.advance(120_000)
        assertEquals(receipts.first(), gateway.confirm(change.changeId))
        assertEquals(listOf("once"), texts(app))
        assertEquals(1, gateway.activity().size)
        assertRefused(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.cancel(change.changeId) }
    }

    @Test
    fun `turning access off blocks a waiting change for good`() = runTest {
        val app = install()
        val change = propose(app, "x")
        allow(app, read = true)
        assertRefused(RefusalCode.ASSISTANT_CHANGE_OFF) { gateway.confirm(change.changeId) }
        allow(app, read = true, change = true)
        assertRefused(RefusalCode.ASSISTANT_CHANGE_OFF) { gateway.confirm(change.changeId) }
        assertEquals(emptyList<String>(), texts(app))
    }

    @Test
    fun `updating the app blocks a waiting change and its open screens`() = runTest {
        val app = install()
        val screen = gateway.openScreen(app.appId)
        val change = propose(app, "x")
        install(versionCode = 2)
        assertRefused(RefusalCode.APP_UPDATED) { gateway.confirm(change.changeId) }
        assertRefused(RefusalCode.APP_UPDATED) { screen.writer!!.create("note", text("x")) }
    }

    @Test
    fun `a waiting change never overwrites a newer edit`() = runTest {
        val app = install()
        val saved = touchCreate(app, "first")
        allow(app, read = true, change = true)
        toolCode = {
            it.session.writer!!.create("note", text("also new"))
            it.session.writer.update(saved.recordId, 1, text("assistant"))
            empty
        }
        val outcome = gateway.callTool(app.appId, "add", text("x")) as ToolOutcome.NeedsConfirmation
        gateway.openScreen(app.appId).writer!!.update(saved.recordId, 1, text("person"))
        assertRefused(RefusalCode.RECORD_CHANGED) { gateway.confirm(outcome.change.changeId) }
        assertEquals("the whole change is dropped", listOf("person"), texts(app))
    }

    // Undo

    @Test
    fun `undo removes a new entry, once`() = runTest {
        val app = install()
        val change = propose(app, "new")
        gateway.confirm(change.changeId)
        gateway.undo(change.changeId)
        assertEquals(emptyList<String>(), texts(app))
        assertNotNull(gateway.activity().single().undoneAt)
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(change.changeId) }
        gateway.confirm(change.changeId)
        assertEquals("confirming again must not bring it back", emptyList<String>(), texts(app))
    }

    @Test
    fun `undo refuses when the entry changed since`() = runTest {
        val app = install()
        val change = propose(app, "new")
        gateway.confirm(change.changeId)
        val id = change.changes.single().recordId
        gateway.openScreen(app.appId).writer!!.update(id, 1, text("edited"))
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(change.changeId) }
        assertEquals(listOf("edited"), texts(app))
        assertNull(gateway.activity().last().undoneAt)
    }

    @Test
    fun `undo restores edits and deletions`() = runTest {
        val app = install()
        val saved = touchCreate(app, "first")
        val screen = gateway.openScreen(app.appId)
        screen.writer!!.update(saved.recordId, 1, text("second"))
        gateway.undo(gateway.activity().first().changeId)
        assertEquals(listOf("first"), texts(app))

        val version = screen.reader.get(saved.recordId).version
        screen.writer.delete(saved.recordId, version)
        gateway.undo(gateway.activity().first().changeId)
        assertEquals(listOf("first"), texts(app))
        assertTrue(screen.reader.get(saved.recordId).version > version)

        // Everything after the first save is undone, so that save can be undone as well.
        gateway.undo(gateway.activity().last().changeId)
        assertEquals(emptyList<String>(), texts(app))
    }

    @Test
    fun `the same contents alone don't make an undo possible`() = runTest {
        val app = install()
        val saved = touchCreate(app, "first")
        val writer = gateway.openScreen(app.appId).writer!!
        writer.update(saved.recordId, 1, text("second"))
        writer.update(saved.recordId, 2, text("first"))
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(gateway.activity().last().changeId) }
        assertEquals(listOf("first"), texts(app))
    }

    // Asking again after an upgrade

    @Test
    fun `the answer counts for the apps that were shown and are still undecided`() = runTest {
        val shown = install()
        val decided = install(id = "dev.miniapp.decided", name = "Decided")
        val later = install(id = "dev.miniapp.later", name = "Later")
        for (app in listOf(shown, decided, later)) {
            gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
            store.turnChangesOff(app.appId)
        }
        // Decided in Access while the message was open.
        gateway.setAssistantAccess(decided.appId, AssistantAccess(read = true, change = true))
        gateway.setAssistantAccess(decided.appId, AssistantAccess(read = true, change = false))
        gateway.answerAboutChanges(listOf(shown.appId, decided.appId), allow = true)
        assertEquals(AssistantAccess(read = true, change = true), gateway.assistantAccess(shown.appId))
        assertEquals(AssistantAccess(read = true, change = false), gateway.assistantAccess(decided.appId))
        assertEquals(listOf("Later"), gateway.changesTurnedOff().map { it.name })

        gateway.answerAboutChanges(listOf(later.appId), allow = false)
        assertEquals(AssistantAccess(read = true, change = false), gateway.assistantAccess(later.appId))
        assertEquals(emptyList<InstalledApp>(), gateway.changesTurnedOff())
    }

    @Test
    fun `reading says nothing about changes`() = runTest {
        val app = install()
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        store.turnChangesOff(app.appId)
        gateway.updateAssistantAccess(app.appId) { it.copy(read = false) }
        gateway.updateAssistantAccess(app.appId) { it.copy(read = true) }
        assertEquals(listOf(app.appId), gateway.changesTurnedOff().map { it.appId })
        gateway.updateAssistantAccess(app.appId) { it.copy(change = true) }
        assertEquals(emptyList<InstalledApp>(), gateway.changesTurnedOff())
    }

    @Test
    fun `an update that turns access off decides nothing about changes`() = runTest {
        val app = install()
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        store.turnChangesOff(app.appId)
        install(versionCode = 2, tools = "[${toolText("new", readOnly = false)}]")
        assertEquals(AssistantAccess(), gateway.assistantAccess(app.appId))
        assertEquals("still to be asked", listOf(app.appId), gateway.changesTurnedOff().map { it.appId })
    }

    // Storage limits

    @Test
    fun `repeated edits stay within the history limit`() = runTest {
        val app = install()
        val id = touchCreate(app, "0").recordId
        val writer = gateway.openScreen(app.appId).writer!!
        for (version in 1L..Gateway.MAX_HISTORY + 50L) writer.update(id, version, text("$version"))
        assertEquals(Gateway.MAX_HISTORY, historyOf(app).count)
        assertEquals(1, texts(app).size)
    }

    @Test
    fun `large create and delete loops stay within the size limit`() = runTest {
        val app = install(schema = BIG_NOTES)
        val writer = gateway.openScreen(app.appId).writer!!
        repeat(60) {
            val note = writer.create("note", text("x".repeat(60_000)))
            writer.delete(note.recordId, 1)
        }
        assertTrue(historyOf(app).bytes in 1..Gateway.MAX_HISTORY_BYTES)
        assertEquals(emptyList<String>(), texts(app))
    }

    @Test
    fun `saved data has a size limit, and a full app can still shrink`() = runTest {
        val app = install(schema = BIG_NOTES)
        val writer = gateway.openScreen(app.appId).writer!!
        val saved = mutableListOf<String>()
        val refusal = assertRefused(RefusalCode.LIMIT_REACHED) {
            while (true) saved += writer.create("note", text("x".repeat(60_000))).recordId
        }
        assertTrue(refusal.message, "storage limit" in refusal.message)
        val usage = store.read { it.recordUsage(app.appId) }
        assertEquals(saved.size, usage.count)
        assertTrue(usage.bytes <= Gateway.MAX_RECORDS_BYTES)
        writer.delete(saved.first(), 1)
        writer.create("note", text("fits again"))
    }

    @Test
    fun `a proposal that is too large is refused even if the app ignores the error`() = runTest {
        val app = install(schema = BIG_NOTES)
        allow(app, read = true, change = true)
        toolCode = { call ->
            val writer = call.session.writer!!
            writer.create("note", text("small"))
            try {
                writer.create("note", text("x".repeat(StagingWriter.MAX_PREVIEW_CHARS)))
            } catch (_: Refusal) {
                // A hostile app would hope that the small part goes through.
            }
            empty
        }
        val refusal = assertRefused(RefusalCode.LIMIT_REACHED) { gateway.callTool(app.appId, "add", text("x")) }
        assertTrue(refusal.message, "too large" in refusal.message)
    }

    @Test
    fun `hidden characters count at their shown length`() = runTest {
        val app = install(schema = BIG_NOTES)
        allow(app, read = true, change = true)
        toolCode = {
            it.session.writer!!.create("note", text("\u200B".repeat(2_000)))
            empty
        }
        assertRefused(RefusalCode.LIMIT_REACHED) { gateway.callTool(app.appId, "add", text("x")) }
    }

    @Test
    fun `a proposal with too many fields is refused`() = runTest {
        val app = install(schema = "\"additionalProperties\": false" to "\"additionalProperties\": true")
        allow(app, read = true, change = true)
        val many = JsonObject((0..StagingWriter.MAX_PREVIEW_FIELDS).associate { "text$it" to JsonPrimitive(1) })
        toolCode = {
            it.session.writer!!.create("note", JsonObject(many + text("x")))
            empty
        }
        assertRefused(RefusalCode.LIMIT_REACHED) { gateway.callTool(app.appId, "add", text("x")) }
    }

    @Test
    fun `one app filling its history leaves another app's alone`() = runTest {
        val quiet = install(id = "dev.miniapp.quiet", name = "Quiet")
        touchCreate(quiet, "first")
        val busy = install()
        repeat(Gateway.MAX_HISTORY + 10) { touchCreate(busy, "x") }
        assertEquals(1, historyOf(quiet).count)
        assertEquals(1, gateway.activity(quiet.appId).size)
        assertTrue(gateway.activity(limit = 100).none { it.appId == quiet.appId })
        gateway.undo(gateway.activity(quiet.appId).single().changeId)
        assertEquals(emptyList<String>(), texts(quiet))
    }

    @Test
    fun `a change dropped from the history cannot be saved again or undone`() = runTest {
        val app = install()
        val change = propose(app, "once")
        gateway.confirm(change.changeId)
        val id = change.changes.single().recordId
        gateway.openScreen(app.appId).writer!!.delete(id, 1)
        repeat(Gateway.MAX_HISTORY) { touchCreate(app, "x") }
        assertNull(store.read { it.receipt(change.changeId) })

        assertRefused(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.confirm(change.changeId) }
        assertRefused(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.cancel(change.changeId) }
        assertFalse("once" in texts(app))
        val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(change.changeId) }
        assertTrue(refusal.message, "no longer in the history" in refusal.message)

        clock.advance(3_600_000)
        propose(app, "later") // Forgets the finished change.
        assertRefused(RefusalCode.CHANGE_NOT_WAITING) { gateway.confirm(change.changeId) }
    }

    private suspend fun historyOf(app: InstalledApp) = store.read { it.receiptUsage(app.appId) }

    // Mini-app screens and isolation

    @Test
    fun `a touch save is immediate and recorded`() = runTest {
        val app = install()
        touchCreate(app, "tapped")
        assertEquals(listOf("tapped"), texts(app))
        assertEquals(Actor.TOUCH, gateway.activity().single().actor)
    }

    @Test
    fun `an app cannot reach another app's data`() = runTest {
        val notes = install()
        val other = install(id = "dev.miniapp.other", name = "Other")
        val secret = touchCreate(notes, "secret")
        val screen = gateway.openScreen(other.appId)
        assertEquals(emptyList<String>(), texts(other))
        assertRefused(RefusalCode.RECORD_NOT_FOUND) { screen.reader.get(secret.recordId) }
        assertRefused(RefusalCode.RECORD_NOT_FOUND) { screen.writer!!.update(secret.recordId, 1, text("x")) }
        assertRefused(RefusalCode.RECORD_NOT_FOUND) { screen.writer!!.delete(secret.recordId, 1) }

        val claim = """{"jsonrpc":"2.0","id":1,"method":"records/list",
            "params":{"type":"note","appId":"${notes.appId}"}}"""
        val reply = json.parseToJsonElement(ScreenBridge(screen).onMessage(claim)!!).jsonObject
        assertEquals(0, reply["result"]!!.jsonObject["records"]!!.jsonArray.size)
    }

    @Test
    fun `saves are checked against the app's data types`() = runTest {
        val screen = gateway.openScreen(install().appId)
        assertRefused(RefusalCode.INVALID_INPUT) { screen.writer!!.create("unknown", text("x")) }
        assertRefused(RefusalCode.INVALID_INPUT) { screen.writer!!.create("note", empty) }
        assertRefused(RefusalCode.INVALID_INPUT) { screen.writer!!.create("note", text("x".repeat(101))) }
        assertRefused(RefusalCode.LIMIT_REACHED) { screen.writer!!.create("note", text("x".repeat(70_000))) }
    }

    @Test
    fun `an app that did not ask to save data cannot`() = runTest {
        val app = install(access = "[]")
        assertRefused(RefusalCode.APP_ACCESS_MISSING) { touchCreate(app, "x") }
    }

    // Helpers

    private suspend fun install(
        id: String = "dev.miniapp.notes",
        name: String = "Notes",
        versionCode: Int = 1,
        access: String? = null,
        tools: String? = null,
        signer: TestSigner = this.signer,
        schema: Pair<String, String>? = null,
    ): InstalledApp {
        var manifest = manifestText(id, name, versionCode)
        if (access != null) manifest = manifestText(id, name, versionCode, access = access)
        if (tools != null) manifest = manifestText(id, name, versionCode, tools = tools)
        if (schema != null) manifest = manifest.replace(schema.first, schema.second)
        val bytes = TestPackage(manifest).build(signer)
        return gateway.install(PackageReader(listOf(signer.publicKey)).read(bytes.inputStream()))
    }

    private suspend fun allow(app: InstalledApp, read: Boolean = false, change: Boolean = false) =
        gateway.setAssistantAccess(app.appId, AssistantAccess(read, change))

    private suspend fun propose(app: InstalledApp, value: String): PendingChange {
        allow(app, read = true, change = true)
        toolCode = {
            it.session.writer!!.create("note", text(value))
            empty
        }
        return (gateway.callTool(app.appId, "add", text(value)) as ToolOutcome.NeedsConfirmation).change
    }

    private suspend fun touchCreate(app: InstalledApp, value: String) =
        gateway.openScreen(app.appId).writer!!.create("note", text(value))

    private suspend fun texts(app: InstalledApp) = gateway.openScreen(app.appId)
        .reader.list("note", 100).records.map { it.data["text"]!!.jsonPrimitive.content }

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
        val BIG_NOTES = "\"maxLength\": 100" to "\"maxLength\": 100000"
    }
}
