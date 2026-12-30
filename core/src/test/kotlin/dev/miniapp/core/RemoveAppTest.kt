package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Removing an app takes everything of it, nothing of another one, and never stops halfway. */
class RemoveAppTest {
    private val clock = FakeClock()
    private val signer = TestSigner()
    private val memory = InMemoryStore()

    /** Runs at the end of the next transaction, before anything in it is saved. */
    private var beforeSaving: (() -> Unit)? = null
    private val store = object : Store by memory {
        override suspend fun <T> transaction(block: suspend (Transaction) -> T): T = memory.transaction { tx ->
            block(tx).also { beforeSaving?.also { beforeSaving = null }?.invoke() }
        }
    }
    private val kept = FakeFiles()

    /** As if the process ended, or the disk failed, once the files should go. */
    private var filesFail = false
    private val files = object : AppFiles by kept {
        override suspend fun keepOnly(appIds: Set<String>) =
            if (filesFail) throw IOException("Stopped") else kept.keepOnly(appIds)
    }
    private val empty = JsonObject(emptyMap())
    private var toolCode: suspend (ToolCall) -> JsonObject = { empty }
    private val gateway = Gateway(store, files, { toolCode(it) }, clock)

    @Test
    fun `everything of the app goes and nothing of another one`() = runTest {
        val notes = install()
        val other = install("dev.miniapp.other", "Other")
        for (app in listOf(notes, other)) {
            allow(app)
            touch(app, "by hand in ${app.name}")
            request(app, "request-${app.name}", "asked in ${app.name}")
        }
        gateway.resizeTile(other.appId, TileSize.WIDE)
        val before = everythingOf(other)

        gateway.remove(notes.appId)

        assertEquals(before, everythingOf(other))
        assertEquals(listOf(other.appId), gateway.board().map { it.app.appId })
        assertEquals(setOf(other.appId), gateway.activity().map { it.appId }.toSet())
        assertEquals(setOf(other.appId), kept.written.keys.map { it.first }.toSet())
        assertEquals(nothing, everythingOf(notes))
        assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.app(notes.appId) }
    }

    @Test
    fun `the same app starts empty when it is installed again`() = runTest {
        val before = install(versionCode = 5)
        allow(before)
        touch(before, "old")
        gateway.remove(before.appId)

        val after = install(versionCode = 1)
        assertNotEquals("nothing that knew the old one reaches the new one", before.appId, after.appId)
        assertEquals(emptyList<String>(), texts(after))
        assertEquals(AssistantAccess(), gateway.assistantAccess(after.appId))
        assertEquals(emptyList<ReceiptSummary>(), gateway.activity())
        assertEquals(setOf(after.appId to after.revision), kept.written.keys)
    }

    @Test
    fun `signer and version are checked again from the next installation on`() = runTest {
        gateway.remove(install().appId)
        val again = install(versionCode = 2)
        allow(again)
        touch(again, "kept")
        assertRefused(RefusalCode.PACKAGE_OTHER_SIGNER) { install(versionCode = 3, by = TestSigner()) }
        assertRefused(RefusalCode.PACKAGE_OLDER_VERSION) { install(versionCode = 1) }
        assertRefused(RefusalCode.PACKAGE_SAME_VERSION) { install(versionCode = 2) }
        assertRefused(RefusalCode.PACKAGE_NAME_TAKEN) { install("dev.miniapp.copy", "NOTES") }
        // A key that this phone doesn't trust is refused by the reader, whether or not the app was here before.
        gateway.remove(again.appId)
        val stranger = TestPackage(manifestText()).build(TestSigner())
        assertRefused(RefusalCode.PACKAGE_BAD_SIGNATURE) {
            PackageReader(listOf(signer.publicKey)).read(stranger.inputStream())
        }
        assertEquals(emptyList<InstalledApp>(), gateway.apps())
    }

    @Test
    fun `a removal that fails removes nothing`() = runTest {
        val app = install()
        allow(app)
        touch(app, "kept")
        val waiting = propose(app, "waiting")
        val before = everythingOf(app)
        beforeSaving = { throw IOException("The disk is full") }
        assertTrue(runCatching { gateway.remove(app.appId) }.exceptionOrNull() is IOException)
        assertEquals(before, everythingOf(app))
        assertEquals(setOf(app.appId to app.revision), kept.written.keys)
        // Not even what was waiting.
        gateway.confirm(waiting.changeId)
        assertEquals(setOf("kept", "waiting"), texts(app).toSet())
    }

    @Test
    fun `files that a stopped removal left go at the next start`() = runTest {
        val notes = install()
        val other = install("dev.miniapp.other", "Other")
        filesFail = true
        // It is removed, and the person hears nothing about a file that can go later.
        gateway.remove(notes.appId)
        assertEquals(listOf(other), gateway.apps())
        assertEquals(2, kept.written.size)

        filesFail = false
        Gateway(store, files, { empty }, clock).deleteLeftFiles()
        assertEquals(setOf(other.appId to other.revision), kept.written.keys)
    }

    @Test
    fun `a removal is finished even when nobody waits for it any more`() = runTest {
        val app = install()
        val saving = CompletableDeferred<Unit>()
        val slow = object : Store by memory {
            override suspend fun <T> transaction(block: suspend (Transaction) -> T): T =
                memory.transaction(block).also {
                    saving.complete(Unit)
                    delay(100)
                }
        }
        val gateway = Gateway(slow, files, { empty }, clock)
        val before = gateway.version.value
        val removing = launch { gateway.remove(app.appId) }
        saving.await()
        removing.cancelAndJoin()
        assertEquals(emptySet<Any>(), kept.written.keys)
        assertTrue(gateway.version.value > before)
    }

    @Test
    fun `a change that is waiting can't be saved afterwards`() = runTest {
        val app = install()
        allow(app)
        val change = propose(app, "late")
        gateway.remove(app.appId)
        val refusal = assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.confirm(change.changeId, "request-1") }
        assertEquals("Notes was removed. Nothing was saved.", refusal.message)
        gateway.cancel(change.changeId)

        val again = install()
        allow(again)
        assertRefused(RefusalCode.CHANGE_NOT_WAITING) { gateway.confirm(change.changeId, "request-1") }
        assertEquals(emptyList<String>(), texts(again))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a tool that is running ends at once and saves nothing`() = runTest {
        val app = install()
        allow(app)
        val started = CompletableDeferred<Unit>()
        var released = false
        toolCode = {
            it.session.writer!!.create("note", text("late"))
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                released = true
            }
        }
        val call =
            async { assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.callTool(app.appId, "add", text("late")) } }
        started.await()
        gateway.remove(app.appId)
        assertEquals("Notes was removed. Nothing was saved.", call.await().message)
        assertTrue("its page must close", released)
        assertEquals("nobody waits for the time limit", 0L, currentTime)
    }

    @Test
    fun `a tool that waits for its turn never starts`() = runTest {
        val notes = install()
        val other = install("dev.miniapp.other", "Other")
        allow(notes)
        allow(other)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val ran = mutableListOf<String>()
        toolCode = { call ->
            ran += call.session.app.name
            started.complete(Unit)
            finish.await()
            empty
        }
        val first = async { gateway.callTool(other.appId, "read", empty) }
        started.await()
        val second = async { assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.callTool(notes.appId, "read", empty) } }
        testScheduler.runCurrent()
        gateway.remove(notes.appId)
        second.await()
        finish.complete(Unit)
        // The other app's tool never noticed.
        assertTrue(first.await() is ToolOutcome.Completed)
        assertEquals(listOf("Other"), ran)
    }

    @Test
    fun `a tool that finishes in the same moment proposes nothing`() = runTest {
        val app = install()
        allow(app)
        toolCode = {
            it.session.writer!!.create("note", text("late"))
            gateway.remove(app.appId)
            empty
        }
        assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.callTool(app.appId, "add", text("late")) }
        assertEquals(emptyList<ReceiptSummary>(), gateway.activity())
    }

    @Test
    fun `an open page gets a clear answer and can't read or write`() = runTest {
        val app = install()
        val saved = touch(app, "private")
        val session = gateway.openScreen(app.appId)
        val bridge = ScreenBridge(session)
        gateway.remove(app.appId)
        for (params in listOf(
            "records/create" to """{"type":"note","data":{"text":"late"}}""",
            "records/update" to """{"id":"${saved.recordId}","expectedVersion":1,"data":{"text":"late"}}""",
            "records/delete" to """{"id":"${saved.recordId}","expectedVersion":1}""",
            "records/get" to """{"id":"${saved.recordId}"}""",
            "records/list" to """{"type":"note"}""",
        )) {
            val reply = bridge.onMessage(
                """{"jsonrpc":"2.0","id":1,"method":"${params.first}","params":${params.second}}""",
            )!!
            assertTrue(reply, "This mini-app is not installed." in reply && "APP_NOT_FOUND" in reply)
            assertFalse(reply, "private" in reply)
        }
        // Nor into the same app when it is installed again.
        val again = install()
        assertRefused(RefusalCode.APP_NOT_FOUND) { session.writer!!.create("note", text("late")) }
        assertEquals(emptyList<String>(), texts(again))
    }

    @Test
    fun `an old change can't be undone, and the rest of its request still can`() = runTest {
        val notes = install()
        val other = install("dev.miniapp.other", "Other")
        allow(notes)
        allow(other)
        val old = touch(notes, "by hand").let { gateway.activity(notes.appId).single().changeId }
        request(notes, "request-1", "alone")
        request(notes, "request-2", "together")
        request(other, "request-2", "together")
        gateway.remove(notes.appId)

        val attempts = listOf<suspend () -> Any>(
            { gateway.undo(old) },
            { gateway.undoRequest("request-1") },
            { gateway.undoLastRequest(only = "request-1") },
        )
        for (undo in attempts) assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { undo() }
        assertEquals(
            "This change is no longer in the history, so it can't be undone.",
            assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(old) }.message,
        )
        assertEquals(listOf("together"), texts(other))
        // What was in the removed app is gone in any case, so nothing is left half undone.
        assertEquals(listOf("Other"), gateway.undoRequest("request-2").map { it.appName })
        assertEquals(emptyList<String>(), texts(other))
    }

    private suspend fun assertLastWasRemoved(gateway: Gateway) {
        val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        assertEquals(
            "The last change was in an app that has been removed, so nothing was undone. Older changes are in Activity.",
            refusal.message,
        )
        assertEquals(refusal.message, refusal.forAssistant)
    }

    @Test
    fun `undoing the last change never goes past one that went with a removed app`() = runTest {
        val notes = install()
        val diary = install("dev.miniapp.diary", "Diary")
        allow(notes)
        allow(diary)
        request(notes, "request-1", "older")
        request(diary, "request-2", "last")
        gateway.remove(diary.appId)

        assertLastWasRemoved(gateway)
        // Also after a restart.
        assertLastWasRemoved(Gateway(store, files, { empty }, clock))
        assertEquals(listOf("older"), texts(notes))

        // What comes later can be undone, and then it is the same again.
        request(notes, "request-3", "newer")
        gateway.undoLastRequest()
        assertLastWasRemoved(gateway)
        assertEquals(listOf("older"), texts(notes))
        // The person sees in the history which change it is.
        gateway.undoRequest("request-1")
        assertEquals(emptyList<String>(), texts(notes))
    }

    @Test
    fun `it says so too when the removed app had the only changes`() = runTest {
        val diary = install()
        allow(diary)
        request(diary, "request-1", "last")
        gateway.remove(diary.appId)
        assertLastWasRemoved(gateway)
        clock.advance(Gateway.UNDO_WITHIN_MILLIS + 1)
        val refusal = assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undoLastRequest() }
        assertTrue(refusal.message, "nothing from the last day" in refusal.message)
    }

    @Test
    fun `removing an app whose changes are older or undone stops no undo`() = runTest {
        val notes = install()
        val diary = install("dev.miniapp.diary", "Diary")
        allow(notes)
        allow(diary)
        request(diary, "request-1", "first")
        request(notes, "request-2", "second")
        request(diary, "request-3", "third")
        gateway.undoLastRequest()
        gateway.remove(diary.appId)
        gateway.undoLastRequest()
        assertEquals(emptyList<String>(), texts(notes))
    }

    @Test
    fun `the rest of the last request can still be undone`() = runTest {
        val notes = install()
        val diary = install("dev.miniapp.diary", "Diary")
        allow(notes)
        allow(diary)
        request(notes, "request-1", "older")
        request(notes, "request-2", "rest")
        request(diary, "request-2", "gone")
        gateway.remove(diary.appId)
        gateway.undoLastRequest()
        assertEquals(listOf("older"), texts(notes))
        assertLastWasRemoved(gateway)
    }

    @Test
    fun `an app whose description can't be read any more can be removed`() = runTest {
        val app = install()
        memory.transaction { it.putApp(app.copy(manifestText = "{}")) }
        gateway.remove(app.appId)
        assertEquals(emptyList<InstalledApp>(), gateway.apps())
    }

    @Test
    fun `only an installed app can be removed`() = runTest {
        val app = install()
        assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.remove("unknown") }
        gateway.remove(app.appId)
        assertRefused(RefusalCode.APP_NOT_FOUND) { gateway.remove(app.appId) }
    }

    // Helpers

    /** What is saved about one app, wherever it is. */
    private data class Everything(
        val app: InstalledApp?,
        val access: AssistantAccess,
        val tile: Tile?,
        val records: List<Record>,
        val receipts: List<Receipt>,
        val files: Set<String>,
    )

    private val nothing = Everything(null, AssistantAccess(), null, emptyList(), emptyList(), emptySet())

    private suspend fun everythingOf(app: InstalledApp) = memory.read { tx ->
        Everything(
            tx.app(app.appId),
            tx.access(app.appId),
            tx.tiles().find { it.appId == app.appId },
            tx.records(app.appId, "note", 100),
            tx.receiptSummaries(app.appId, 100).map { tx.receipt(it.changeId)!! },
            kept.written.keys.filter { it.first == app.appId }.map { it.second }.toSet(),
        )
    }

    private suspend fun install(
        id: String = "dev.miniapp.notes",
        name: String = "Notes",
        versionCode: Int = 1,
        by: TestSigner = signer,
    ): InstalledApp = gateway.install(
        PackageReader(listOf(by.publicKey)).read(
            TestPackage(manifestText(id, name, versionCode)).build(by).inputStream(),
        ),
    )

    private suspend fun allow(app: InstalledApp) =
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))

    private suspend fun touch(app: InstalledApp, value: String) =
        gateway.openScreen(app.appId).writer!!.create("note", text(value))

    private suspend fun propose(app: InstalledApp, value: String): PendingChange {
        toolCode = {
            it.session.writer!!.create("note", text(value))
            empty
        }
        return (gateway.callTool(app.appId, "add", text(value)) as ToolOutcome.NeedsConfirmation).change
    }

    private suspend fun request(app: InstalledApp, id: String, value: String) =
        gateway.confirm(propose(app, value).changeId, id)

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
}
