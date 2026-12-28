package dev.miniapp.platform

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.service.notification.StatusBarNotification
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.InstalledApp
import dev.miniapp.platform.assistant.Caller
import dev.miniapp.platform.assistant.ChangeNotices
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What the person sees after the assistant changed something, with the app's real door, store and notices. */
@RunWith(AndroidJUnit4::class)
class ChangeNoticesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixtures = TestPlatform()
    private val context = fixtures.context
    private val app = EntryPointAccessors.fromApplication(context, TestAccess::class.java)
    private val gateway = app.gateway()
    private val manager = context.getSystemService(NotificationManager::class.java)

    @Before
    fun allowNotices() = runBlocking<Unit> {
        app.database().useWriterConnection { it.executeSQL("DELETE FROM apps") }
        manager.cancelAll()
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation
            .executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
            .let { ParcelFileDescriptor.AutoCloseInputStream(it) }.use { it.readBytes() }
    }

    @After
    fun close() {
        manager.cancelAll()
        fixtures.close()
    }

    @Test
    fun aChangeOpensNoScreenAndItsNoticeUndoesTheWholeRequest() = runBlocking<Unit> {
        val quickLog = install()
        val screens = instrumentation.addMonitor(null as String?, null, false)
        add(quickLog, "Tea")
        add(quickLog, "Milk")
        assertEquals(0, screens.hits)
        val notice = notices().single().notification
        assertEquals("Added 2 Entries to Quick Log", notice.extras.getString(Notification.EXTRA_TEXT))
        assertEquals("a locked phone must not show it", Notification.VISIBILITY_PRIVATE, notice.visibility)
        val public = notice.publicVersion
        assertEquals("The assistant changed something", public.extras.getString(Notification.EXTRA_TITLE))
        val shown = listOf(Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT)
            .mapNotNull { public.extras.getCharSequence(it) }
        assertEquals("nothing else on a locked phone", emptyList<CharSequence>(), shown)
        assertEquals("no Undo there either", null, public.actions)
        val undo = notice.actions.single()
        assertEquals("Undo", undo.title)
        assertTrue("needs an unlocked phone", undo.isAuthenticationRequired)

        undo.actionIntent.send()
        waitUntil { notices().isEmpty() }
        assertTrue(gateway.activity().all { it.undoneAt != null })
        assertEquals(0, screens.hits)
        instrumentation.removeMonitor(screens)
    }

    @Test
    fun aNoticeGoesWhenItsRequestIsUndoneElsewhere() = runBlocking<Unit> {
        val quickLog = install()
        add(quickLog, "Tea", "request-1")
        add(quickLog, "Milk", "request-2")
        waitUntil { notices().size == 2 }
        gateway.undoLastRequest()
        waitUntil { notices().size == 1 }
        assertEquals("request-1", notices().single().tag)
    }

    @Test
    fun aNoticeSaysWhyItCannotBeUndone() = runBlocking<Unit> {
        val quickLog = install()
        add(quickLog, "Tea", "request-1")
        val undo = notices().single().notification.actions.single().actionIntent
        val saved = gateway.savedBy("request-1").single().changes.single()
        assertEquals("Tea", saved.name)
        app.database().useWriterConnection { it.executeSQL("UPDATE records SET version = version + 1") }
        undo.send()
        waitUntil { notices().single().notification.actions == null }
        val text = notices().single().notification.extras.getString(Notification.EXTRA_TEXT)!!
        assertEquals("This can't be undone because the Entry “Tea” has changed since.", text)
    }

    @Test
    fun anUndoByTheAssistantIsShownToo() = runBlocking<Unit> {
        val quickLog = install()
        add(quickLog, "Tea", "request-1")
        undoLast("undoing-once")
        waitUntil { notices().singleOrNull()?.id == ChangeNotices.UNDONE_ID }
        val notice = notices().single().notification
        assertEquals("Entry “Tea” is gone again, in Quick Log", notice.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(null, notice.actions)
        assertEquals("The assistant changed something", notice.publicVersion.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun undosNeverReplaceEachOthersNotices() = runBlocking<Unit> {
        val quickLog = install()
        repeat(5) { add(quickLog, "Tea $it", "request-$it") }
        // An assistant can use an id again.
        for (id in listOf("undoing-a", "undoing-b", "undoing-a", "undoing-b", "undoing-a")) undoLast(id)
        // Android adds a summary of its own when an app has several notices, so only these are counted.
        fun undone() = notices().filter { it.id == ChangeNotices.UNDONE_ID }
        waitUntil { undone().size == 5 }
        val words = undone().map { it.notification.extras.getString(Notification.EXTRA_TEXT) }.toSet()
        assertEquals(List(5) { "Entry “Tea $it” is gone again, in Quick Log" }.toSet(), words)
    }

    @Test
    fun noNoticeTellsWhatWasInARemovedApp() = runBlocking<Unit> {
        val quickLog = install()
        add(quickLog, "Tea", "request-1")
        add(quickLog, "Milk", "request-2")
        undoLast("undoing-before-removal")
        waitUntil { notices().any { it.id == ChangeNotices.UNDONE_ID } }
        app.remover().remove(quickLog.appId)
        waitUntil { notices().isEmpty() }
    }

    private suspend fun undoLast(request: String) = app.door().undoLast(request, object : Caller {
        override val alive = true
        override fun result(result: DoorResult) = assertEquals("$result", DoorStatus.DONE, result.status)
    })

    private suspend fun install(): InstalledApp =
        gateway.install(fixtures.reader.read(fixtures.packageOf("quick-log").inputStream())).also {
            gateway.setAssistantAccess(it.appId, AssistantAccess(read = true, change = true))
        }

    private suspend fun add(quickLog: InstalledApp, note: String, request: String = "request-0") {
        var answer: DoorResult? = null
        app.door().call(
            request, quickLog.appId, "add_entry", """{"note":"$note","value":1}""",
            object : Caller {
                override val alive = true
                override fun result(result: DoorResult) { answer = result }
            },
        )
        assertEquals("$answer", DoorStatus.DONE, answer?.status)
        // Posting takes a moment.
        waitUntil { notices().any { it.tag == request && note in gateway.savedBy(request).toString() } }
    }

    private fun notices(): List<StatusBarNotification> =
        manager.activeNotifications.filter {
            it.id in setOf(ChangeNotices.ID, ChangeNotices.UNDONE_ID) && it.notification.channelId == ChangeNotices.CHANNEL
        }

    private suspend fun waitUntil(done: suspend () -> Boolean) = withTimeout(10_000) { while (!done()) delay(50) }
}
