package dev.miniapp.core

import dev.miniapp.core.testing.FakeClock
import dev.miniapp.core.testing.FakeFiles
import dev.miniapp.core.testing.InMemoryStore
import dev.miniapp.core.testing.TestPackage
import dev.miniapp.core.testing.TestSigner
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** Nobody can see what the assistant changes on a locked phone. So it changes nothing there, whoever calls the gateway. */
class LockedPhoneTest {
    private val signer = TestSigner()
    private val store = InMemoryStore()
    private var locked = false
    private var runs = 0
    private var whileRunning = {}
    private val gateway = Gateway(
        store,
        FakeFiles(),
        { call ->
            runs++
            whileRunning()
            call.session.writer?.create("note", text("tea"))
            JsonObject(emptyMap())
        },
        FakeClock(),
        isLocked = { locked },
    )

    @Test
    fun `a tool that changes something doesn't start, and reading goes on`() = runTest {
        val app = install()
        locked = true
        assertLocked { gateway.callTool(app.appId, "add", text("tea")) }
        assertLocked { gateway.callTool(app.appId, "add-note", text("tea")) }
        assertEquals(0, runs)
        gateway.callTool(app.appId, "read", JsonObject(emptyMap()))
        assertEquals(1, runs)
    }

    @Test
    fun `a phone that is locked while the tool runs gets no waiting change`() = runTest {
        val app = install()
        whileRunning = { locked = true }
        assertLocked { gateway.callTool(app.appId, "add", text("tea")) }
        assertEquals(1, runs)
        assertEquals(0, saved(app))
    }

    @Test
    fun `a waiting change is not saved for the assistant`() = runTest {
        val app = install()
        val change = propose(app)
        locked = true
        assertLocked { gateway.confirm(change, "request-1") }
        assertEquals(0, saved(app))
        locked = false
        gateway.confirm(change, "request-1")
        assertEquals(1, saved(app))
    }

    @Test
    fun `the assistant and its notice undo nothing, and the person still can`() = runTest {
        val app = install()
        gateway.confirm(propose(app), "request-1")
        locked = true
        assertLocked { gateway.undoLastRequest() }
        assertLocked { gateway.undoLastRequest(only = "request-1") }
        assertEquals(1, saved(app))
        // Android asks for the unlock before the platform's own notice does this.
        gateway.undoRequest("request-1")
        assertEquals(0, saved(app))
    }

    private suspend fun install(): InstalledApp {
        val app = gateway.install(
            PackageReader(listOf(signer.publicKey)).read(TestPackage(manifestText()).build(signer).inputStream()),
        )
        gateway.setAssistantAccess(app.appId, AssistantAccess(read = true, change = true))
        return app
    }

    private suspend fun propose(app: InstalledApp) =
        (gateway.callTool(app.appId, "add", text("tea")) as ToolOutcome.NeedsConfirmation).change.changeId

    private suspend fun saved(app: InstalledApp) = store.read { it.recordUsage(app.appId) }.count

    private fun text(value: String) = JsonObject(mapOf("text" to JsonPrimitive(value)))

    private suspend fun assertLocked(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Refusal) {
            assertEquals(RefusalCode.PHONE_LOCKED, e.code)
            assertEquals("The phone is locked, so nothing was changed.", e.forAssistant)
            return
        }
        throw AssertionError("Expected a refusal")
    }
}
