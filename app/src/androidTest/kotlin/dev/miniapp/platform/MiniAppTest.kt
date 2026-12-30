package dev.miniapp.platform

import android.net.Uri
import android.provider.Settings
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.MessageHandler
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.ScreenBridge
import dev.miniapp.core.ToolOutcome
import dev.miniapp.platform.web.BrowserStorage
import dev.miniapp.platform.web.MiniAppPage
import dev.miniapp.platform.web.WebViewSupport
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
    fun everyAppAndToolCallHasItsOwnOriginAndProfile() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        val probe = install("probe-app")
        platform.allow(probe, read = true)
        val screens = listOf(quickLog, probe).map { app ->
            val open = platform.open(app)
            withTimeout(10_000) { while (open.run("location.origin") != "\"${open.page.origin}\"") delay(50) }
            val profile = withContext(Dispatchers.Main) {
                assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
                WebViewCompat.getProfile(open.page.view).name
            }
            open.close()
            assertEquals("https://${app.appId}.invalid", open.page.origin)
            open.page.origin to profile
        }
        assertNotEquals(screens[0].second, screens[1].second)
        val tools = List(2) {
            platform.gateway.callTool(probe.appId, "origin", JsonObject(emptyMap())).forAssistant.toString()
        }
        assertTrue(tools.toString(), tools.all { "https://tool-" in it })
        assertNotEquals("each tool call has a new origin", tools[0], tools[1])
    }

    @Test
    fun theBridgeAcceptsOnlyTheAppsOwnMainFrame() = runBlocking<Unit> {
        val app = install("probe-app")
        val received = CopyOnWriteArrayList<String>()
        withContext(Dispatchers.Main) {
            val page = MiniAppPage.open(
                platform.context,
                app.appId,
                platform.folder(app),
                app.appId,
                handler = object : MessageHandler {
                    override suspend fun onMessage(text: String): String? {
                        received += text
                        return null
                    }
                },
                onStopped = {},
            )
            fun send(text: String, origin: String, mainFrame: Boolean) =
                page.receive(page.view, WebMessageCompat(text), Uri.parse(origin), mainFrame, SilentReply)
            send("frame", page.origin, mainFrame = false)
            send("other app", "https://other.invalid", mainFrame = true)
            send("lookalike", page.origin + ".example", mainFrame = true)
            send("not secure", page.origin.replace("https", "http"), mainFrame = true)
            send("own", page.origin, mainFrame = true)
            withTimeout(5_000) { while (received.isEmpty()) delay(20) }
            delay(200)
            page.close()
            send("closed", page.origin, mainFrame = true)
        }
        assertEquals(listOf("own"), received.toList())
    }

    @Test
    fun aPageThatFloodsTheBridgeIsStopped() = runBlocking<Unit> {
        val hostile = install("hostile-app")
        platform.allow(hostile, read = true)
        for (group in listOf("flood", "large")) {
            val refusal = assertRefused(RefusalCode.TOOL_FAILED) { attack(hostile, group) }
            assertTrue(refusal.message, "too many requests" in refusal.message.orEmpty())
        }
    }

    @Test
    fun browserStorageIsUnavailable() = runBlocking<Unit> {
        val hostile = install("hostile-app")
        platform.allow(hostile, read = true)
        val reply = attack(hostile, "storage").forAssistant.toString()
        assertTrue(reply, "\"recovered\":[]" in reply)
    }

    @Test
    fun storageLeftByAnOriginIsDeleted() = runBlocking<Unit> {
        assumeTrue(WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA))
        val origin = "https://tool-storage-test.invalid"
        val page = withContext(Dispatchers.Main) {
            // An ordinary page, because a guarded one can't store anything to delete.
            WebView(platform.context).apply {
                settings.javaScriptEnabled = true
                loadDataWithBaseURL("$origin/", "<title>Stored</title>", "text/html", "utf-8", null)
            }
        }
        suspend fun databases(): String {
            page.run("window.found = null; indexedDB.databases().then((all) => { window.found = all.length })")
            return withTimeout(10_000) {
                var found = page.run("window.found")
                while (found == "null") {
                    delay(50)
                    found = page.run("window.found")
                }
                found
            }
        }
        withTimeout(10_000) { while (page.run("document.title") != "\"Stored\"") delay(50) }
        page.run("const request = indexedDB.open('left'); request.onsuccess = () => request.result.close()")
        withTimeout(10_000) { while (databases() != "1") delay(50) }
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { done ->
                BrowserStorage.delete(WebStorage.getInstance(), origin) { done.resume(Unit) }
            }
        }
        assertEquals("0", databases())
        withContext(Dispatchers.Main) { page.destroy() }
    }

    @Test
    fun codeStillRunningAfterAnAnswerIsStopped() = runBlocking<Unit> {
        val probe = install("probe-app")
        val quickLog = install("quick-log")
        platform.allow(probe, read = true)
        platform.allow(quickLog, read = true)
        repeat(3) {
            val reply = platform.gateway.callTool(probe.appId, "answer_then_loop", JsonObject(emptyMap()))
            assertTrue("answered" in reply.forAssistant.toString())
            assertTrue("No entries yet" in latest(quickLog))
        }
    }

    @Test
    fun codeStillRunningWhenAScreenClosesIsStopped() = runBlocking<Unit> {
        val probe = install("probe-app")
        val quickLog = install("quick-log")
        val open = platform.open(probe)
        withTimeout(10_000) { while (open.run("document.title") != "\"Probe\"") delay(50) }
        open.run("setTimeout(() => { for (;;); }, 0)")
        delay(500)
        open.close()
        platform.open(quickLog).apply { saveEntry("Still works", "1") }.close()
    }

    @Test
    fun aToolPausesTheOpenScreenWithAnExplanation() = runBlocking<Unit> {
        val probe = install("probe-app")
        val quickLog = install("quick-log")
        platform.allow(probe, read = true)
        val stopped = CompletableDeferred<String>()
        platform.open(quickLog) { stopped.complete(it) }.waitForText("Save")
        platform.gateway.callTool(probe.appId, "origin", JsonObject(emptyMap()))
        assertTrue("paused" in withTimeout(5_000) { stopped.await() })
    }

    @Test
    fun anOpenScreenShowsWhatADataToolChangedWithoutBeingPaused() = runBlocking<Unit> {
        val app = install("quick-log")
        platform.allow(app, read = true, change = true)
        platform.save(app, "entry", arguments("note" to "Walk", "value" to 7))
        val stopped = CompletableDeferred<String>()
        val open = platform.open(app) { stopped.complete(it) }
        open.waitForText("Walk")

        val found = platform.gateway.callTool(app.appId, "find-entry", arguments("value-min" to 7))
        val item = (found as ToolOutcome.Completed).found!!.items.single()
        val proposed = platform.gateway.callTool(
            app.appId,
            "change-entry",
            arguments("_id" to item.id, "_version" to item.version, "note" to "Swim"),
        ) as ToolOutcome.NeedsConfirmation
        platform.gateway.confirm(proposed.change.changeId)
        open.waitForText("Swim")
        platform.gateway.undo(proposed.change.changeId)
        open.waitForText("Walk")

        assertFalse(stopped.isCompleted)
        open.close()
    }

    @Test
    fun aBasicToolAddsAnItemWithoutTheAppsCode() = runBlocking<Unit> {
        // Probe has no tool of its own that adds and finishes, so only the platform can have done this.
        val probe = install("probe-app")
        platform.allow(probe, read = true, change = true)
        val proposed = platform.gateway.callTool(probe.appId, "add-entry", arguments("note" to "Added", "value" to 7))
            as ToolOutcome.NeedsConfirmation
        platform.gateway.confirm(proposed.change.changeId)
        suspend fun count() =
            (platform.gateway.callTool(probe.appId, "find-entry", arguments()) as ToolOutcome.Completed)
                .found!!.items.size
        assertEquals(1, count())
        platform.gateway.undo(proposed.change.changeId)
        assertEquals(0, count())
    }

    @Test
    fun anAppReadsAllItsRecordsInPages() = runBlocking<Unit> {
        val app = install("quick-log")
        val days = (1..366).map { arguments("note" to "Day $it", "value" to it) }
        platform.save(app, "entry", *days.toTypedArray())
        val open = platform.open(app)
        withTimeout(20_000) { while (open.run("document.querySelectorAll('li').length") != "366") delay(100) }
        val different = "new Set([...document.querySelectorAll('li span')].map((note) => note.textContent)).size"
        assertEquals("366", open.run(different))
        assertEquals("\"Day 366\"", open.run("document.querySelector('li span').textContent"))
        open.close()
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
    fun anOpenPageEndsWhenItsAppIsRemovedAndCannotSave() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        val probe = install("probe-app")
        platform.allow(probe, read = true)
        platform.open(quickLog).apply { saveEntry("Tea", "1") }.close()
        val stopped = CompletableDeferred<String>()
        val session = platform.gateway.openScreen(quickLog.appId)
        val bridge = ScreenBridge(session)
        platform.open(quickLog) { stopped.complete(it) }.waitForText("Tea")

        platform.gateway.remove(quickLog.appId)
        val entry = arguments("type" to "entry", "data" to arguments("note" to "Late", "value" to 1))
        val request = arguments("jsonrpc" to "2.0", "id" to 1, "method" to "records/create", "params" to entry)
        val late = bridge.onMessage(request.toString()).orEmpty()
        assertTrue(late, "APP_NOT_FOUND" in late)
        withContext(Dispatchers.Main) { withTimeout(10_000) { MiniAppPage.forget(quickLog.appId) } }
        assertEquals("This app was removed.", withTimeout(5_000) { stopped.await() })
        assertFalse(platform.folder(quickLog).exists())
        assertRefused(RefusalCode.APP_NOT_FOUND) { platform.gateway.openScreen(quickLog.appId) }
        session.close()
        // Another app runs as before.
        assertTrue("\"records\":[]" in send(probe, "records/list", arguments("type" to "entry")))
    }

    @Test
    fun aRunningToolEndsWhenItsAppIsRemoved() = runBlocking<Unit> {
        val probe = install("probe-app")
        val quickLog = install("quick-log")
        platform.allow(probe, read = true, change = true)
        platform.allow(quickLog, read = true)
        val call = async(Dispatchers.Default) {
            assertRefused(RefusalCode.APP_NOT_FOUND) {
                platform.gateway.callTool(probe.appId, "stage_then_hang", JsonObject(emptyMap()))
            }
        }
        // Long enough for its page to start, and shorter than its time limit.
        delay(2_000)
        assertTrue("the tool has already ended", call.isActive)
        platform.gateway.remove(probe.appId)
        val refusal = withTimeout(5_000) { call.await() }
        assertTrue(refusal.message.orEmpty(), "was removed. Nothing was saved." in refusal.message.orEmpty())
        assertEquals(0, platform.gateway.activity().size)
        assertTrue("No entries yet" in latest(quickLog))
    }

    @Test
    fun aCrashedPageIsReportedAndThePlatformKeepsRunning() = runBlocking<Unit> {
        val probe = install("probe-app")
        platform.allow(probe, read = true)
        val stopped = CompletableDeferred<String>()
        val open = platform.open(probe) { stopped.complete(it) }
        withContext(Dispatchers.Main) { open.page.view.loadUrl("chrome://crash") }
        assertEquals("This app crashed.", withTimeout(10_000) { stopped.await() })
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

    private suspend fun attack(app: InstalledApp, group: String) = platform.gateway
        .callTool(app.appId, "attack", arguments("tcp" to "127.0.0.1:9", "stun" to "127.0.0.1:9", "group" to group))

    private object SilentReply : JavaScriptReplyProxy() {
        override fun postMessage(message: String) = Unit
        override fun postMessage(arrayBuffer: ByteArray) = Unit
        override fun executeJavaScript(
            script: String,
            receiver: WebViewOutcomeReceiver<String, JavaScriptExecutionException>?,
        ) = Unit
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
                    platform.context.contentResolver,
                    Settings.Global.AIRPLANE_MODE_ON,
                    0,
                ) != if (on) 1 else 0
                ) delay(50)
        }
        // The setting changes before the network does, and later tests need the network.
        if (!on) withTimeout(60_000) { while (phoneAddress() == null) delay(100) }
    }
}
