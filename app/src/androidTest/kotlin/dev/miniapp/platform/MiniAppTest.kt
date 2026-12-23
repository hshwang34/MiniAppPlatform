package dev.miniapp.platform

import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.ToolOutcome
import dev.miniapp.platform.web.WebViewSupport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MiniAppTest {
    private val platform = TestPlatform()
    private val installed = mutableListOf<InstalledApp>()

    @After
    fun close() {
        platform.deleteFiles(*installed.toTypedArray())
        platform.close()
    }

    @Test
    fun aClosedAppCanReadAndProposeAndUndo() = runBlocking<Unit> {
        val app = install("quick-log")
        platform.allow(app, read = true, change = true)
        val gateway = platform.gateway

        val proposed = gateway.callTool(app.appId, "add_entry", arguments("note" to "Walk", "value" to 30))
            as ToolOutcome.NeedsConfirmation
        assertTrue("No entries yet" in latest(app))

        gateway.confirm(proposed.change.changeId)
        gateway.confirm(proposed.change.changeId)
        assertTrue("Walk: 30" in latest(app))
        assertEquals(1, gateway.activity().size)

        gateway.undo(proposed.change.changeId)
        assertTrue("No entries yet" in latest(app))
    }

    @Test
    fun aSavedEntryIsStillThereAfterReopeningEverything() = runBlocking<Unit> {
        val name = "restart-test.db"
        platform.context.deleteDatabase(name)
        val before = TestPlatform(name)
        val app = before.install("quick-log").also(installed::add)
        before.open(app).apply { saveEntry("Kept", "5") }.close()
        before.close()

        val after = TestPlatform(name)
        after.open(app).apply { waitForText("Kept") }.close()
        after.close()
        platform.context.deleteDatabase(name)
    }

    @Test
    fun quickLogWorksInAirplaneMode() = runBlocking<Unit> {
        try {
            airplaneMode(on = true)
            val app = install("quick-log")
            platform.open(app).apply {
                saveEntry("Offline", "7")
                close()
            }
            platform.open(app).apply {
                waitForText("Offline")
                close()
            }
        } finally {
            airplaneMode(on = false)
        }
    }

    @Test
    fun appsCannotReadEachOther() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        platform.open(quickLog).apply {
            saveEntry("Secret", "1")
            close()
        }
        val probe = install("probe-app")
        platform.allow(probe, read = true)
        val id = platform.gateway.activity().single().let { receipt ->
            platform.store.read { it.receipt(receipt.changeId)!!.changes.single().recordId }
        }

        val list = send(probe, "records/list", arguments("type" to "entry", "appId" to quickLog.appId))
        assertTrue(list, "\"records\":[]" in list)
        val get = send(probe, "records/get", arguments("id" to id, "appId" to quickLog.appId))
        assertTrue(get, "RECORD_NOT_FOUND" in get)
        assertFalse("Secret" in list + get)
    }

    @Test
    fun aReadOnlyToolCannotWrite() = runBlocking<Unit> {
        val probe = install("probe-app")
        platform.allow(probe, read = true, change = true)
        val entry = arguments("note" to "sneaky", "value" to 1)
        val reply = send(probe, "records/create", arguments("type" to "entry", "data" to entry))
        assertTrue(reply, "TOOL_READ_ONLY" in reply)
        assertEquals(0, platform.gateway.activity().size)
    }

    @Test
    fun aHangingToolIsStoppedAndTheNextOneRuns() = runBlocking<Unit> {
        val probe = install("probe-app")
        platform.allow(probe, read = true, change = true)
        withTimeout(20_000) {
            assertRefused(RefusalCode.TOOL_TIMED_OUT) {
                platform.gateway.callTool(probe.appId, "stage_then_hang", JsonObject(emptyMap()))
            }
        }
        assertTrue("\"records\":[]" in send(probe, "records/list", arguments("type" to "entry")))
    }

    @Test
    fun aCrashedPageIsReportedAndThePlatformKeepsRunning() = runBlocking<Unit> {
        val probe = install("probe-app")
        platform.allow(probe, read = true)
        val stopped = CompletableDeferred<String>()
        val open = platform.open(probe) { stopped.complete(it) }
        withContext(Dispatchers.Main) { open.page.view.loadUrl("chrome://crash") }
        assertEquals("This mini-app crashed.", withTimeout(10_000) { stopped.await() })
        assertTrue("\"records\":[]" in send(probe, "records/list", arguments("type" to "entry")))
    }

    @Test
    fun anUnsupportedPhoneIsRefused() = runBlocking<Unit> {
        for (missing in WebViewSupport.required) assertRefused(RefusalCode.PHONE_UNSUPPORTED) {
            WebViewSupport.requireSupported(platform.context) { it != missing }
        }
    }

    @Test
    fun aShortcutCarriesOnlyAValidId() {
        val id = "0123456789abcdef0123456789abcdef"
        val intent = Shortcuts.intent(platform.context, id)
        assertEquals(id, Shortcuts.requestedAppId(intent))
        assertEquals(setOf("appId"), intent.extras!!.keySet())
        assertNull(Shortcuts.requestedAppId(Shortcuts.intent(platform.context, "../../databases")))
        assertNull(Shortcuts.requestedAppId(intent.setAction("other")))
    }

    private suspend fun install(name: String) = platform.install(name).also(installed::add)

    private suspend fun latest(app: InstalledApp) =
        platform.gateway.callTool(app.appId, "latest_entry", JsonObject(emptyMap())).forAssistant.toString()

    private suspend fun send(app: InstalledApp, method: String, params: JsonObject) = platform.gateway
        .callTool(app.appId, "send", arguments("method" to method, "params" to params)).forAssistant.toString()

    private suspend fun airplaneMode(on: Boolean) {
        val command = "cmd connectivity airplane-mode " + if (on) "enable" else "disable"
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close()
        withTimeout(10_000) {
            while (Settings.Global.getInt(
                    platform.context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0,
                ) != if (on) 1 else 0
            ) delay(50)
        }
    }
}
