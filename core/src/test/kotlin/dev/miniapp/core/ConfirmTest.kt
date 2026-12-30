package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A change counts as saved once it is saved, and not a moment before or never. What the store does between its last
 * write and its answer takes time, and here other callers use that time.
 */
class ConfirmTest {
    private val memory = InMemoryStore()

    /** Set for one transaction. It is over for the store then, and the one who asked for it has not heard yet. */
    private var ending: Ending? = null

    private class Ending(val fails: Boolean) {
        val reached = CompletableDeferred<Unit>()
    }

    private val store = object : Store by memory {
        override suspend fun <T> transaction(block: suspend (Transaction) -> T): T {
            val ending = ending.also { ending = null } ?: return memory.transaction(block)
            val result = runCatching {
                memory.transaction { tx -> block(tx).also { if (ending.fails) throw IOException("The disk is full") } }
            }
            ending.reached.complete(Unit)
            delay(100)
            return result.getOrThrow()
        }
    }
    private val empty = JsonObject(emptyMap())
    private val signer = TestSigner()
    private var toolCode: suspend (ToolCall) -> JsonObject = { empty }
    private val gateway = Gateway(store, FakeFiles(), { toolCode(it) }, FakeClock())

    @Test
    fun `a second tap while a save fails is not told that it was saved`() = runTest {
        val app = install()
        val change = propose(app, "tea")
        val failing = Ending(fails = true).also { ending = it }
        val first = async { runCatching { gateway.confirm(change.changeId) }.exceptionOrNull() }
        failing.reached.await()
        // Nothing is saved, and this is the time when the first one doesn't know that yet.
        val receipt = gateway.confirm(change.changeId)
        assertTrue(first.await() is IOException)
        assertEquals(change.changeId, receipt.changeId)
        assertEquals(listOf("tea"), texts(app))
        // The failure of the first must not make the change wait again.
        assertEquals(receipt, gateway.confirm(change.changeId))
        assertRefusal(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.cancel(change.changeId) }
        assertEquals(listOf("tea"), texts(app))
    }

    @Test
    fun `a change can be cancelled when its save failed`() = runTest {
        val app = install()
        val change = propose(app, "tea")
        val failing = Ending(fails = true).also { ending = it }
        val first = async { runCatching { gateway.confirm(change.changeId) }.exceptionOrNull() }
        failing.reached.await()
        gateway.cancel(change.changeId)
        assertTrue(first.await() is IOException)
        assertRefusal(RefusalCode.CHANGE_NOT_WAITING) { gateway.confirm(change.changeId) }
        assertEquals(emptyList<String>(), texts(app))
    }

    @Test
    fun `a change that is being saved can't be cancelled`() = runTest {
        val app = install()
        val change = propose(app, "tea")
        val saving = Ending(fails = false).also { ending = it }
        val first = async { gateway.confirm(change.changeId) }
        saving.reached.await()
        assertRefusal(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.cancel(change.changeId) }
        assertEquals(change.changeId, first.await().changeId)
        assertEquals(listOf("tea"), texts(app))
    }

    @Test
    fun `a save that nobody waits for any more still counts, and is never made twice`() = runTest {
        val app = install()
        val change = propose(app, "tea")
        val version = gateway.version.value
        val saving = Ending(fails = false).also { ending = it }
        val first = launch { gateway.confirm(change.changeId) }
        saving.reached.await()
        first.cancelAndJoin()
        assertTrue("the screens must read again", gateway.version.value > version)

        // Without its receipt, only the mark says that it was saved.
        gateway.openScreen(app.appId).writer!!.delete(change.changes.single().recordId, 1)
        repeat(Gateway.MAX_HISTORY) { gateway.openScreen(app.appId).writer!!.create("note", text("x")) }
        assertRefusal(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.confirm(change.changeId) }
        assertRefusal(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.cancel(change.changeId) }
        assertTrue("tea" !in texts(app))
    }

    @Test
    fun `an app that is removed while its change is saved takes the change along`() = runTest {
        val app = install()
        val change = propose(app, "tea")
        val saving = Ending(fails = false).also { ending = it }
        val first = async { gateway.confirm(change.changeId) }
        saving.reached.await()
        gateway.remove(app.appId)
        first.await()
        assertRefusal(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.confirm(change.changeId) }
        assertRefusal(RefusalCode.CHANGE_ALREADY_SAVED) { gateway.cancel(change.changeId) }
    }

    private suspend fun install(): InstalledApp {
        val bytes = TestPackage(manifestText()).build(signer)
        return gateway.install(PackageReader(listOf(signer.publicKey)).read(bytes.inputStream())).also {
            gateway.setAssistantAccess(it.appId, AssistantAccess(read = true, change = true))
        }
    }

    private suspend fun propose(app: InstalledApp, value: String): PendingChange {
        toolCode = {
            it.session.writer!!.create("note", text(value))
            empty
        }
        return (gateway.callTool(app.appId, "add", text(value)) as ToolOutcome.NeedsConfirmation).change
    }

    private suspend fun texts(app: InstalledApp) = gateway.openScreen(app.appId)
        .reader.list("note", 200).records.map { it.data["text"]!!.jsonPrimitive.content }

    private fun text(value: String) = JsonObject(mapOf("text" to JsonPrimitive(value)))
}
