package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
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
    private val gateway = Gateway(InMemoryStore(), files, { toolCode(it) }, clock)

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

    // Assistant access

    @Test
    fun `assistant access starts off`() = runTest {
        val app = install()
        toolCode = { fail("must not run"); empty }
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
        toolCode = { it.session.list("note", 10); empty }
        assertRefused(RefusalCode.ASSISTANT_READ_OFF) { gateway.callTool(app.appId, "add", text("x")) }
    }

    @Test
    fun `turning access off while a tool runs withholds its result`() = runTest {
        val app = install()
        allow(app, read = true)
        toolCode = { allow(app); empty }
        assertRefused(RefusalCode.ASSISTANT_READ_OFF) { gateway.callTool(app.appId, "read", empty) }
    }

    // Tools

    @Test
    fun `a tool marked read-only cannot write`() = runTest {
        val app = install()
        val saved = touchCreate(app, "original")
        allow(app, read = true, change = true)
        val writes = listOf<suspend (AppSession) -> Unit>(
            { it.create("note", text("sneaky")) },
            { it.update(saved.recordId, 1, text("sneaky")) },
            { it.delete(saved.recordId, 1) },
        )
        for (write in writes) {
            toolCode = { write(it.session); empty }
            assertRefused(RefusalCode.TOOL_READ_ONLY) { gateway.callTool(app.appId, "read", empty) }
        }
        assertEquals(listOf("original"), texts(app))
    }

    @Test
    fun `refuses unknown tools and invalid input`() = runTest {
        val app = install()
        allow(app, read = true, change = true)
        toolCode = { fail("must not run"); empty }
        assertRefused(RefusalCode.TOOL_NOT_FOUND) { gateway.callTool(app.appId, "missing", empty) }
        assertRefused(RefusalCode.INVALID_INPUT) { gateway.callTool(app.appId, "add", empty) }
        assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.callTool("nope", "add", empty) }
    }

    @Test
    fun `a tool that hangs is stopped and its late writes are refused`() = runTest {
        val app = install()
        allow(app, change = true)
        lateinit var session: AppSession
        toolCode = {
            session = it.session
            session.create("note", text("staged"))
            awaitCancellation()
        }
        assertRefused(RefusalCode.TOOL_TIMED_OUT) { gateway.callTool(app.appId, "add", text("x")) }
        assertEquals(Gateway.TOOL_TIMEOUT_MILLIS, testScheduler.currentTime)
        assertRefused(RefusalCode.SESSION_CLOSED) { session.create("note", text("late")) }
        assertEquals(emptyList<String>(), texts(app))
    }

    @Test
    fun `a tool that reports an error proposes nothing`() = runTest {
        val app = install()
        allow(app, change = true)
        toolCode = {
            it.session.create("note", text("x"))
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
            repeat(AppSession.MAX_STAGED + 1) { call.session.create("note", text("x")) }
            empty
        }
        assertRefused(RefusalCode.LIMIT_REACHED) { gateway.callTool(app.appId, "add", text("x")) }
        toolCode = {
            it.session.update(saved.recordId, 1, text("b"))
            it.session.delete(saved.recordId, 1)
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
        assertEquals(emptyList<Receipt>(), gateway.activity())

        val receipt = gateway.confirm(change.changeId)
        assertEquals(listOf("new"), texts(app))
        assertEquals(Actor.ASSISTANT, receipt.actor)
        assertEquals(listOf(receipt), gateway.activity())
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
        assertRefused(RefusalCode.APP_UPDATED) { screen.create("note", text("x")) }
    }

    @Test
    fun `a waiting change never overwrites a newer edit`() = runTest {
        val app = install()
        val saved = touchCreate(app, "first")
        allow(app, read = true, change = true)
        toolCode = {
            it.session.create("note", text("also new"))
            it.session.update(saved.recordId, 1, text("assistant"))
            empty
        }
        val outcome = gateway.callTool(app.appId, "add", text("x")) as ToolOutcome.NeedsConfirmation
        gateway.openScreen(app.appId).update(saved.recordId, 1, text("person"))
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
        gateway.openScreen(app.appId).update(id, 1, text("edited"))
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(change.changeId) }
        assertEquals(listOf("edited"), texts(app))
        assertNull(gateway.activity().last().undoneAt)
    }

    @Test
    fun `undo restores edits and deletions`() = runTest {
        val app = install()
        val saved = touchCreate(app, "first")
        val screen = gateway.openScreen(app.appId)
        screen.update(saved.recordId, 1, text("second"))
        gateway.undo(gateway.activity().first().changeId)
        assertEquals(listOf("first"), texts(app))

        val version = screen.get(saved.recordId).version
        screen.delete(saved.recordId, version)
        gateway.undo(gateway.activity().first().changeId)
        assertEquals(listOf("first"), texts(app))
        assertTrue(screen.get(saved.recordId).version > version)

        // The text matches the first save again, but that save's receipt must not match the record.
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(gateway.activity().last().changeId) }
    }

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
        assertRefused(RefusalCode.RECORD_NOT_FOUND) { screen.get(secret.recordId) }
        assertRefused(RefusalCode.RECORD_NOT_FOUND) { screen.update(secret.recordId, 1, text("x")) }
        assertRefused(RefusalCode.RECORD_NOT_FOUND) { screen.delete(secret.recordId, 1) }

        val claim = """{"jsonrpc":"2.0","id":1,"method":"records/list",
            "params":{"type":"note","appId":"${notes.appId}"}}"""
        val reply = json.parseToJsonElement(ScreenBridge(screen).onMessage(claim)!!).jsonObject
        assertEquals(0, reply["result"]!!.jsonObject["records"]!!.jsonArray.size)
    }

    @Test
    fun `saves are checked against the app's data types`() = runTest {
        val screen = gateway.openScreen(install().appId)
        assertRefused(RefusalCode.INVALID_INPUT) { screen.create("unknown", text("x")) }
        assertRefused(RefusalCode.INVALID_INPUT) { screen.create("note", empty) }
        assertRefused(RefusalCode.INVALID_INPUT) { screen.create("note", text("x".repeat(101))) }
        assertRefused(RefusalCode.LIMIT_REACHED) { screen.create("note", text("x".repeat(70_000))) }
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
    ): InstalledApp {
        var manifest = manifestText(id, name, versionCode)
        if (access != null) manifest = manifestText(id, name, versionCode, access = access)
        if (tools != null) manifest = manifestText(id, name, versionCode, tools = tools)
        val bytes = TestPackage(manifest).build(signer)
        return gateway.install(PackageReader(listOf(signer.publicKey)).read(bytes.inputStream()))
    }

    private suspend fun allow(app: InstalledApp, read: Boolean = false, change: Boolean = false) =
        gateway.setAssistantAccess(app.appId, AssistantAccess(read, change))

    private suspend fun propose(app: InstalledApp, value: String): PendingChange {
        allow(app, read = true, change = true)
        toolCode = { it.session.create("note", text(value)); empty }
        return (gateway.callTool(app.appId, "add", text(value)) as ToolOutcome.NeedsConfirmation).change
    }

    private suspend fun touchCreate(app: InstalledApp, value: String) =
        gateway.openScreen(app.appId).create("note", text(value))

    private suspend fun texts(app: InstalledApp) = gateway.openScreen(app.appId)
        .list("note", 100).map { it.data["text"]!!.jsonPrimitive.content }

    private fun text(value: String) = JsonObject(mapOf("text" to JsonPrimitive(value)))

    private suspend fun assertRefused(code: RefusalCode, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Refusal) {
            assertEquals(code, e.code)
            return
        }
        fail("Expected $code")
    }
}
