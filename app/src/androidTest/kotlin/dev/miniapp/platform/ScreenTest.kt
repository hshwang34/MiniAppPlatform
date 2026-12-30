package dev.miniapp.platform

import android.app.Dialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.ChangePreview
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PendingChange
import dev.miniapp.core.PreviewField
import dev.miniapp.core.PreviewValue
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.Tile
import dev.miniapp.core.TileSize
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.UsedTool
import dev.miniapp.core.ValueKind
import dev.miniapp.design.DarkColors
import dev.miniapp.design.LightColors
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.ui.ChangeWords
import dev.miniapp.platform.ui.ConfirmSheet
import dev.miniapp.screens.Licenses
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the app as a person would. The app is real, except that the test installs the packages. */
@RunWith(AndroidJUnit4::class)
class ScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixtures = TestPlatform()
    private val context = fixtures.context
    private val app = EntryPointAccessors.fromApplication(context, TestAccess::class.java)
    private val gateway = app.gateway()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun removeEverything() = runBlocking<Unit> {
        app.database().useWriterConnection { it.executeSQL("DELETE FROM apps") }
        firstLaunchIsDone(context, true)
    }

    @After
    fun close() {
        scenario?.close()
        fixtures.close()
    }

    /** You shows the person's own apps and name, and keeps the name and whom they follow. */
    @Test
    fun youIsAProfileWithTheAppsThePersonMade() = runBlocking<Unit> {
        context.getSharedPreferences("you", 0).edit().clear().commit()
        launch()
        click("You")
        waitFor("No apps made yet")
        waitFor("Make your first app")
        install("quick-log")
        waitFor("Made 1 app")
        waitFor("Make another")
        // The examples of a test build.
        waitFor("Ana")
        // Far down, and the bar floats over the end of the page.
        compose.onNodeWithContentDescription("Follow Ana").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitForButton("Stop following Ana")
        compose.onNode(hasText("Sam Sample") and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasSetTextAction()).size() == 1 }
        compose.onNode(hasSetTextAction()).performTextReplacement("  Robin ")
        click("Save")
        waitFor("Robin")
        scenario!!.close()
        launch()
        click("You")
        waitFor("Robin")
        compose.onNode(hasText("Quick Log") and hasClickAction()).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitFor("Two weeks")
        click("Open")
        waitForPage { "Save" in pageText() }
    }

    /** Opens every license text that the app carries, also those with 2 MB. */
    @Test
    fun everyLicenseCanBeRead() {
        launch()
        click("You")
        click("Settings")
        waitFor("Licenses")
        compose.onNode(hasText("Licenses") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        val titles = Licenses.of(context.assets).all.map { it.title }
        assertTrue("$titles", titles.size >= 4 && titles.first() == "Libraries in this app")
        for (title in titles) {
            waitFor(title)
            compose.onNode(hasText(title) and hasClickAction()).performScrollTo().performClick()
            compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasTestTag("license")).size() == 1 }
            click("Back")
        }
        waitFor(titles.last())
        click("Back")
        waitFor("About")
    }

    @Test
    fun aTileShowsTheLastScreenUntilSomethingElseChangesTheApp() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        val kept = File(context.noBackupFilesDir, "last-screens/${quickLog.appId}")
        fun pictures() = kept.list().orEmpty().filter { it != "draft" }
        launch()
        click("Quick Log")
        waitForPage { "Save" in pageText() }
        // Only a page that has drawn itself leaves a picture.
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasContentDescription("Opening")).size() == 0 }
        assertEquals(emptyList<String>(), pictures())
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(TIMEOUT) { pictures().size == 1 }
        val picture = BitmapFactory.decodeFile(File(kept, pictures().single()).path)
        assertTrue("the app's own words are in it", (0 until picture.width step 3).any { x -> (0 until picture.height step 3).any { y -> picture.getColor(x, y).luminance() < 0.2f } })
        waitFor("Nothing saved yet")

        // As when the assistant saves something while the app is closed.
        fixtures.save(gateway, quickLog, "entry", arguments("note" to "Walk", "value" to 30))
        waitFor("1 saved item")
        compose.waitUntil(TIMEOUT) { pictures().isEmpty() }
    }

    @Test
    fun aPageThatMayBeOldLeavesNoPicture() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(read = true, change = true))
        launch()
        click("Quick Log")
        waitForPage { "Save" in pageText() }
        val outcome = gateway.callTool(quickLog.appId, "add_entry", arguments("note" to "Walk", "value" to 30))
        gateway.confirm((outcome as ToolOutcome.NeedsConfirmation).change.changeId)
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        waitFor("1 saved item")
        // Long enough for a picture, which the other test gets in this time.
        delay(3_000)
        assertEquals(emptyList<String>(), File(context.noBackupFilesDir, "last-screens/${quickLog.appId}").list().orEmpty().filter { it != "draft" })
    }

    /** Designs put their main button at the bottom with 100vh. That was 0 here, so the button sat in the middle. */
    @Test
    fun aPageKnowsHowHighItIs() = runBlocking<Unit> {
        install("quick-log")
        launch()
        click("Quick Log")
        waitForPage { "Save" in pageText() }
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        val heights = page!!.run(
            """(() => {
                const probe = document.createElement('div');
                probe.style.cssText = 'position:absolute;height:100vh';
                document.body.append(probe);
                const height = probe.getBoundingClientRect().height;
                probe.remove();
                return Math.round(height) + ' of ' + window.innerHeight;
            })()""",
        ).trim('"')
        val (page100, shown) = heights.split(" of ").map(String::toInt)
        assertTrue(heights, shown > 300 && abs(page100 - shown) <= 1)
    }

    /** The builder's DayField: the app's own words, and the phone's date field over them, see-through. */
    @Test
    fun aTapOnASeeThroughDateFieldOpensTheCalendar() = runBlocking<Unit> {
        install("quick-log")
        launch()
        click("Quick Log")
        waitForPage { "Save" in pageText() }
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        val view = page!!
        val (x, y) = view.run(
            """(() => {
                const box = document.createElement('div');
                box.style = 'position:fixed;top:40%;left:10%;width:80%;height:56px;background:white;z-index:9';
                const day = document.createElement('input');
                day.type = 'date';
                day.id = 'day';
                day.style = 'position:absolute;inset:0;width:100%;height:100%;min-height:0;margin:0;padding:0;border:0;opacity:0';
                box.append('No day yet', day);
                document.body.append(box);
                day.onclick = () => { try { day.showPicker(); } catch { } };
                day.oninput = () => { window.chosen = (window.chosen || 0) + 1; };
                const at = day.getBoundingClientRect();
                return [at.x + at.width / 3, at.y + at.height / 2].map((n) => n * window.devicePixelRatio).join(' ');
            })()""",
        ).trim('"').split(' ').map { it.toFloat() }
        val corner = IntArray(2)
        scenario!!.onActivity { view.getLocationOnScreen(corner) }
        shell("input tap ${(corner[0] + x).toInt()} ${(corner[1] + y).toInt()}")
        fun set() = instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("android:id/button1")?.firstOrNull()
        withTimeout(TIMEOUT) { while (set() == null) delay(100) }
        assertTrue(set()!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        withTimeout(TIMEOUT) { while (view.run("document.getElementById('day').value") == "\"\"") delay(100) }
        assertEquals("the app hears of it once", "1", view.run("window.chosen"))
        assertEquals("\"${LocalDate.now()}\"", view.run("document.getElementById('day').value"))
    }

    @Test
    fun aShortcutOpensQuickLog() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
    }

    /** What an app has to do for its own inner screens, and nothing more. */
    @Test
    fun backLeavesAnInnerScreenBeforeItLeavesTheApp() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
        touchPage()
        inPage("addEventListener('popstate', () => { document.title = 'came back' }); history.pushState({}, '')")
        compose.waitUntil(TIMEOUT) { goesBack() }
        back()
        waitForPage { "came back" in inPage("document.title") }
        assertTrue("the app is still open", "Save" in pageText())
        back()
        waitFor("Nothing saved yet")
    }

    /** Apps made before the kit told the phone about inner screens only show a button. */
    @Test
    fun backPressesTheAppsOwnBackButtonIfItTellsNothing() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
        inPage(
            """(() => {
                const back = document.createElement('button');
                back.ariaLabel = 'Back';
                back.style = 'position:fixed;top:40px;left:0;width:48px;height:48px';
                back.onclick = () => { document.title = 'came back'; back.remove(); };
                document.body.append(back);
            })()""",
        )
        touchPage()
        // Longer than the page is looked at after a touch.
        delay(1_500)
        back()
        waitForPage { "came back" in inPage("document.title") }
        assertTrue("the app is still open", "Save" in pageText())
        delay(1_500)
        back()
        waitFor("Nothing saved yet")
    }

    @Test
    fun aPageThatAddsScreensByItselfCantHoldThePerson() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
        touchPage()
        inPage("addEventListener('popstate', () => setTimeout(() => { history.pushState({}, ''); document.title = 'again' }, 1100)); history.pushState({}, '')")
        compose.waitUntil(TIMEOUT) { goesBack() }
        back()
        waitForPage { "again" in inPage("document.title") }
        back()
        waitFor("Nothing saved yet")
    }

    @Test
    fun aTouchAfterBackMakesTheNextInnerScreenCount() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPage { "Save" in pageText() }
        touchPage()
        inPage("addEventListener('popstate', () => { document.title = 'came back' }); history.pushState({}, '')")
        compose.waitUntil(TIMEOUT) { goesBack() }
        back()
        waitForPage { "came back" in inPage("document.title") }
        touchPage()
        inPage("document.title = 'inside'; history.pushState({}, '')")
        compose.waitUntil(TIMEOUT) { goesBack() }
        back()
        waitForPage { "came back" in inPage("document.title") }
        assertTrue("the app is still open", "Save" in pageText())
        back()
        waitFor("Nothing saved yet")
    }

    /** Chromium skips every screen that a page adds before the person has touched it, so a real app is always touched first. */
    private suspend fun touchPage() {
        inPage("window.touched = false; addEventListener('pointerup', () => { window.touched = true }, { once: true })")
        // A page that is still busy can miss a touch. A person touches again.
        waitForPage {
            scenario!!.onActivity {
                val page = it.window.decorView.findWebView()!!
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    MotionEvent.obtain(now, now, action, 1f, 1f, 0).run { page.dispatchTouchEvent(this); recycle() }
                }
            }
            delay(50)
            inPage("window.touched") == "true"
        }
    }

    private fun goesBack(): Boolean {
        var can = false
        scenario!!.onActivity { can = it.window.decorView.findWebView()?.canGoBack() == true }
        return can
    }

    private fun back() {
        // The screen has to draw once before Back belongs to the page.
        compose.waitForIdle()
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    /** The only test that types into Command and goes the whole way. The others start at the confirmation. */
    @Test
    fun aTypedEntryIsPreviewedDeclinedConfirmedAndUndone() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(change = true))
        launch()
        openCommand()
        click("Add entry")
        typeInto("Note", "Walk\u200B")
        typeInto("Number", "30")
        clickRun()
        waitFor("Add this to Quick Log?")
        compose.waitUntil(TIMEOUT) { !keyboardVisible() }
        compose.onNodeWithText("Add to Quick Log").assertIsDisplayed()
        compose.onNodeWithText("Don't add").assertIsDisplayed()
        compose.onNodeWithTag("changes").performScrollToNode(hasText("Walk⟦U+200B⟧"))
        // The app's own titles, not its keys.
        compose.onNodeWithTag("changes").performScrollToNode(hasText("Number"))

        click("Don't add")
        waitFor("Not added. Nothing was saved.", scroll = true)
        assertEquals(0, compose.onAllNodesWithText("Add to Quick Log").size())
        assertEquals(0, gateway.activity().size)

        // What was typed is still there.
        clickRun()
        approve("Add to Quick Log")
        waitFor("Added to Quick Log. You can undo this in Activity.", scroll = true)
        assertEquals(1, gateway.activity().size)

        click("Activity")
        waitFor("Added Entry “Walk⟦U+200B⟧”")
        waitFor("Tool from Quick Log: Add entry")
        click("Undo")
        withTimeout(TIMEOUT) { while (gateway.activity().single().undoneAt == null) delay(50) }
        waitFor("Undone")
    }

    @Test
    fun aSavedItemIsFoundChangedAndDeleted() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(read = true, change = true))
        fixtures.save(gateway, quickLog, "entry", arguments("note" to "Walk\u200B", "value" to 30))
        launch()
        openCommand()
        waitFor("Basic tools")
        waitFor("Tools from Quick Log")

        find()
        // The characters that the app hid are visible here too.
        waitFor("Walk⟦U+200B⟧", scroll = true)
        clickBelow("Change")
        typeInto("Number", "45")
        clickRun()
        approve("Change in Quick Log")
        waitFor("Changed in Quick Log. You can undo this in Activity.", scroll = true)

        find()
        waitFor("45", scroll = true)
        clickBelow("Delete")
        clickRun()
        approve("Delete from Quick Log")
        waitFor("Deleted from Quick Log. You can undo this in Activity.", scroll = true)

        find()
        waitFor("Found nothing.", scroll = true)
        assertEquals(3, gateway.activity(quickLog.appId).size)
    }

    @Test
    fun goingBackCancels() = cancels { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK) }

    @Test
    fun swipingTheSheetAwayCancels() = cancels {
        compose.onNodeWithText("Add this to Quick Log?").performTouchInput {
            swipe(center, center + Offset(0f, 3_000f), durationMillis = 200)
        }
    }

    @Test
    fun tappingOutsideTheSheetCancels() = cancels {
        val screen = context.resources.displayMetrics
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                now, SystemClock.uptimeMillis(), action, screen.widthPixels / 2f, screen.heightPixels / 12f, 0,
            )
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
    }

    @Test
    fun aLongValueCannotPushTheButtonsAway() {
        showSheet(text = "long ".repeat(1_800), expiresIn = 60_000)
        compose.onNodeWithText("Add to Test").assertIsDisplayed()
        compose.onNodeWithText("Don't add").assertIsDisplayed()
    }

    @Test
    fun approvingWaitsUntilEverythingHasBeenOnScreen() {
        val confirmed = AtomicInteger()
        showSheet(text = "long ".repeat(400), expiresIn = 60_000, confirmed)
        compose.onNodeWithText("1 change: 1 added").assertIsDisplayed()
        waitForPart("Scroll to the end, then tap Add.")
        compose.onNodeWithText("Add to Test").assertIsNotEnabled().performClick()
        assertEquals(0, confirmed.get())
        readToTheEnd()
        click("Add to Test")
        assertEquals(1, confirmed.get())
    }

    @Test
    fun anExpiredChangeCanOnlyBeClosed() {
        val confirmed = AtomicInteger()
        val cancelled = AtomicInteger()
        showSheet(text = "Walk", expiresIn = 3_000, confirmed, cancelled)
        waitFor("This change expired. Nothing was saved.")
        assertEquals(0, compose.onAllNodesWithText("Add to Test").size())
        assertEquals(0, compose.onAllNodesWithText("Don't add").size())
        click("Close")
        assertEquals(1, cancelled.get())
        assertEquals(0, confirmed.get())
    }

    @Test
    fun quickTapsOnAccessEndWhereTheLastOneLeftIt() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        // Otherwise Android's own question would lie over the switches.
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        launch()
        // Without opening the app, so access can be turned off without running it.
        waitFor("Quick Log")
        compose.onNode(hasText("Quick Log") and hasClickAction()).performTouchInput { longClick() }
        click("Access for Quick Log")
        waitFor("Can read Quick Log")
        val read = compose.onNode(isToggleable() and hasText("Can read Quick Log"))
        val change = compose.onNode(isToggleable() and hasText("Can make changes"))
        repeat(5) { read.performClick() }
        repeat(4) { change.performClick() }
        withTimeout(10_000) {
            while (gateway.assistantAccess(quickLog.appId) != AssistantAccess(read = true)) delay(50)
        }
        delay(500)
        assertEquals(AssistantAccess(read = true, change = false), gateway.assistantAccess(quickLog.appId))
    }

    @Test
    fun oneMessageTellsWhereChangesWereTurnedOff() = runBlocking<Unit> {
        fillBoard()
        // What the upgrade leaves behind. RoomStoreTest runs the upgrade itself.
        for (name in BOARD.take(2)) app.database().useWriterConnection {
            it.executeSQL("INSERT INTO access VALUES ('$name', 1, 0, 1)")
        }
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        launch()
        waitForPart("Changes stay off in Life in Pixels and Sound Diary until you allow them")
        waitForPart("saves at once, deletions too")
        compose.onNodeWithText("The assistant can't make changes now").assertIsDisplayed()
        click("Allow changes")
        withTimeout(TIMEOUT) { while (gateway.changesTurnedOff().isNotEmpty()) delay(50) }
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithText("Allow changes").size() == 0 }
        assertEquals(
            listOf(true, true, false), BOARD.map { gateway.assistantAccess(it).change },
        )
    }

    @Test
    fun theBoardShowsOneWideTileAboveTwoSmallOnes() = runBlocking<Unit> {
        fillBoard()
        launch()
        waitFor("Sound Diary")
        val (wide, left, right) = BOARD.map(::tile)
        assertTrue("$wide is not as wide as both of $left and $right", wide.left == left.left && abs(wide.right - right.right) <= 1)
        // One name needs more lines than the other, and the tiles still match.
        assertEquals(left.top to left.bottom, right.top to right.bottom)
        assertTrue(wide.bottom < left.top && left.right < right.left)
    }

    @Test
    fun holdingATileArrangesTheBoardWithoutDragging() = runBlocking<Unit> {
        fillBoard()
        launch()
        waitFor("Sound Diary")
        compose.onNode(hasText("Sound Diary") and hasClickAction()).performTouchInput { longClick() }
        waitForSaid("Sound Diary, 2 of 3, small")
        // The app has not opened, and taps now select.
        compose.onNodeWithText("Done").assertIsDisplayed()
        click("Earlier")
        waitForSaid("Sound Diary, 1 of 3, small")
        compose.onNodeWithText("Earlier").assertIsNotEnabled()
        click("Wide")
        waitForSaid("Sound Diary, 1 of 3, wide")
        assertEquals(listOf("Sound Diary" to TileSize.WIDE, BOARD[0] to TileSize.WIDE, BOARD[2] to TileSize.SMALL), tiles())
        assertTrue(tile("Sound Diary").bottom < tile(BOARD[0]).top)

        // With two wide tiles above it, it is under the panel until the person scrolls.
        compose.onNode(hasText(BOARD[2]) and hasClickAction()).performScrollTo()
        click(BOARD[2])
        waitForSaid("${BOARD[2]}, 3 of 3, small")
        compose.onNodeWithText("Later").assertIsNotEnabled()
        click("Undo")
        waitFor("Sound Diary")
        click("Undo")
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithText("Undo").size() == 0 }
        assertEquals(BOARD, tiles().map { it.first })
        assertEquals(listOf(TileSize.WIDE, TileSize.SMALL, TileSize.SMALL), tiles().map { it.second })

        // Back leaves arranging, not the platform.
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        waitForButton("Make")
        assertEquals(0, compose.onAllNodesWithText("Done").size())
    }

    @Test
    fun aScreenReaderCanArrangeFromTheTileItself() = runBlocking<Unit> {
        fillBoard()
        launch()
        waitFor("Sound Diary")
        fun node() = compose.onNode(hasText("Sound Diary") and hasClickAction()).fetchSemanticsNode()
        fun act(label: String) {
            val actions = node().config[SemanticsActions.CustomActions]
            compose.runOnUiThread { actions.single { it.label == label }.action() }
        }
        val id = node().id
        act("Move later")
        waitFor("Sound Diary, 3 of 3, small")
        // The same node, so the screen reader is still on this tile and not on the one that took its place.
        assertEquals(id, node().id)
        assertEquals(listOf("Access", "Move earlier", "Make wide", "Change", "Remove"), node().config[SemanticsActions.CustomActions].map { it.label })
        act("Make wide")
        waitFor("Sound Diary, 3 of 3, wide")
        assertEquals(listOf(BOARD[0], BOARD[2], "Sound Diary"), tiles().map { it.first })
        assertEquals(id, node().id)
    }

    @Test
    fun aHeldTileOffersToRemoveItsAppAndAsksFirst() = runBlocking<Unit> {
        fillBoard()
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(read = true, change = true))
        fixtures.save(gateway, quickLog, "entry", arguments("note" to "Tea", "value" to 1), arguments("note" to "Milk", "value" to 2))
        app.pictures().keep(quickLog.appId, dark = false, at = 1) { it.write(1) }
        val old = gateway.activity().first().changeId
        val others = tiles().dropLast(1)
        launch()
        waitFor("Sound Diary")
        val tile = compose.onNode(hasText("Quick Log") and hasClickAction())
        tile.performScrollTo()
        tile.performTouchInput { longClick() }

        click("Remove Quick Log")
        waitFor("Remove Quick Log?")
        waitForPart("2 saved items and its history. This can't be undone.")
        clickInSheet("Keep")
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithText("Remove Quick Log?").size() == 0 }
        assertEquals(others + ("Quick Log" to TileSize.SMALL), tiles())

        click("Remove Quick Log")
        clickInSheet("Remove")
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithText("Quick Log").size() == 0 }
        assertEquals(others, tiles())
        assertEquals(emptyList<Any>(), gateway.activity())
        assertEquals(AssistantAccess(), gateway.assistantAccess(quickLog.appId))
        assertRefused(RefusalCode.UNDO_NOT_POSSIBLE) { gateway.undo(old) }
        withTimeout(TIMEOUT) { while (quickLog.appId in app.pictures().appIds()) delay(50) }
        assertFalse(File(context.filesDir, "miniapps/${quickLog.appId}").exists())

        val again = install("quick-log")
        assertEquals(0, gateway.board().single { it.app.appId == again.appId }.savedItems)
        assertEquals(AssistantAccess(), gateway.assistantAccess(again.appId))
    }

    @Test
    fun aScreenReaderCanRemoveFromTheTileItself() = runBlocking<Unit> {
        fillBoard(listOf("Sound Diary"))
        launch()
        waitFor("Sound Diary")
        val actions = compose.onNode(hasText("Sound Diary") and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnUiThread { actions.single { it.label == "Remove" }.action() }
        waitFor("Remove Sound Diary?")
        assertTrue(
            "the question is a heading",
            SemanticsProperties.Heading in compose.onNodeWithText("Remove Sound Diary?").fetchSemanticsNode().config,
        )
        clickInSheet("Remove")
        waitFor("Nothing here yet")
        assertEquals(emptyList<Any>(), gateway.apps())
    }

    @Test
    fun removingTheLastAppEndsArranging() = runBlocking<Unit> {
        fillBoard(listOf("Sound Diary"))
        launch()
        waitFor("Sound Diary")
        compose.onNode(hasText("Sound Diary") and hasClickAction()).performTouchInput { longClick() }
        click("Remove Sound Diary")
        clickInSheet("Remove")
        waitFor("Nothing here yet")
        waitForButton("Make")
        assertEquals(0, compose.onAllNodesWithText("Done").size())
    }

    @Test
    fun anAppCanBeRemovedFromAccessAndHomeFollows() = runBlocking<Unit> {
        fillBoard(listOf("Sound Diary"))
        install("quick-log")
        launch()
        waitFor("Quick Log")
        compose.onNode(hasText("Quick Log") and hasClickAction()).performTouchInput { longClick() }
        click("Access for Quick Log")
        waitFor("Can read Quick Log")
        compose.onNode(hasText("Remove app") and hasClickAction()).performScrollTo().performClick()
        clickInSheet("Remove")
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithText("Can read Quick Log").size() == 0 }
        waitFor("Sound Diary")
        assertEquals(listOf("Sound Diary"), tiles().map { it.first })
        assertEquals(0, compose.onAllNodesWithText("Quick Log").size())
    }

    @Test
    fun anAppWhoseDescriptionCantBeReadCanBeRemovedFromAccess() = runBlocking<Unit> {
        // These have an empty description.
        fillBoard(listOf("Sound Diary", "Broken"))
        launch()
        waitFor("Broken")
        compose.onNode(hasText("Broken") and hasClickAction()).performTouchInput { longClick() }
        click("Access for Broken")
        waitForPart("Its description can't be read")
        compose.onNode(hasText("Remove app") and hasClickAction()).performScrollTo().performClick()
        clickInSheet("Remove")
        waitFor("Sound Diary")
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithText("Broken").size() == 0 }
        assertEquals(listOf("Sound Diary"), tiles().map { it.first })
    }

    @Test
    fun aShortcutOfARemovedAppOpensNothingOfIt() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        app.remover().remove(quickLog.appId)
        launch(Shortcuts.intent(context, quickLog.appId))
        waitForPart("is not installed")
        assertFalse("Save" in pageText())
    }

    @Test
    fun quickTapsMoveATileOnceEach() = runBlocking<Unit> {
        fillBoard()
        launch()
        waitFor(BOARD[0])
        compose.onNode(hasText(BOARD[0]) and hasClickAction()).performTouchInput { longClick() }
        waitForSaid("${BOARD[0]}, 1 of 3, wide")
        val later = compose.onNode(hasText("Later") and hasClickAction()).fetchSemanticsNode()
        compose.runOnUiThread { repeat(2) { later.config[SemanticsActions.OnClick].action!!() } }
        waitForSaid("${BOARD[0]}, 3 of 3, wide")
        assertEquals(listOf("Sound Diary", BOARD[2], BOARD[0]), tiles().map { it.first })
    }

    @Test
    fun aTileMovedFarStaysInViewAfterArranging() = runBlocking<Unit> {
        val names = (1..14).map { "App $it" }
        fillBoard(names)
        launch()
        waitFor("App 1")
        compose.onNode(hasText("App 1") and hasClickAction()).performTouchInput { longClick() }
        repeat(13) {
            click("Later")
            waitForSaid("App 1, ${it + 2} of 14, wide")
        }
        compose.onNode(hasText("App 1") and hasClickAction()).assertIsDisplayed()
        click("Done")
        waitForButton("Make")
        compose.onNode(hasText("App 1") and hasClickAction()).assertIsDisplayed()
    }

    @Test
    fun aNarrowScreenGivesEveryTileTheWholeWidth() {
        // The density that makes this screen 320dp wide, where two small tiles would be too narrow.
        val density = context.resources.displayMetrics.widthPixels * 160 / 320
        withSetting("wm density $density", "wm density reset") {
            runBlocking { fillBoard() }
            launch()
            waitFor("Sound Diary")
            val (first, second) = BOARD.map(::tile)
            assertEquals(first.left to first.right, second.left to second.right)
            assertTrue(first.bottom < second.top)
        }
    }

    @Test
    fun largeTextGivesEveryTileTheWholeWidth() {
        val before = shell("settings get system font_scale").toFloatOrNull() ?: 1f
        withSetting("settings put system font_scale 2.0", "settings put system font_scale $before") {
            runBlocking { fillBoard() }
            launch()
            waitFor("Sound Diary")
            val (first, second) = BOARD.map(::tile)
            assertEquals(first.left to first.right, second.left to second.right)
            assertTrue(first.bottom < second.top)

            compose.onNode(hasText(BOARD[0]) and hasClickAction()).performTouchInput { longClick() }
            for (button in listOf("Earlier", "Later", "Done")) {
                compose.onNodeWithText(button).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            }
            // Both sizes look the same here.
            assertEquals(0, compose.onAllNodesWithText("Small").size())
            click("Later")
            waitForSaid("${BOARD[0]}, 2 of 3")
        }
    }

    @Test
    fun largeTextKeepsEveryActionInReach() {
        val before = shell("settings get system font_scale").toFloatOrNull() ?: 1f
        withSetting("settings put system font_scale 2.0", "settings put system font_scale $before") {
            val confirmed = AtomicInteger()
            val name = "Life in Pixels and Sounds"
            showSheet(text = "long ".repeat(40), expiresIn = 60_000, confirmed, appName = name, fields = 4)
            assertEquals(2f, context.resources.configuration.fontScale)
            compose.onNodeWithText("1 change: 1 added").assertIsDisplayed()
            compose.onNodeWithText("Add to $name").assertIsNotEnabled()
            val screen = context.resources.displayMetrics.heightPixels
            for (button in listOf("Add to $name", "Don't add")) {
                val node = compose.onNodeWithText(button)
                node.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertHasClickAction()
                assertTrue(button, node.fetchSemanticsNode().boundsInWindow.bottom <= screen)
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNode(hasText(button) and !hasClickAction(), useUnmergedTree = true)
                    .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
                val layout = layouts.single()
                val width = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
                // The size is in whole pixels, so up to one pixel of difference is only rounding.
                val fits = layout.multiParagraph.height <= layout.size.height + 1 && width <= layout.size.width + 1
                assertTrue("$button is cut off: $width in ${layout.size}", fits && !layout.multiParagraph.didExceedMaxLines)
            }
            // The question and the source stay readable, even when they have to scroll.
            compose.onNodeWithTag("changes").performScrollToNode(hasText("Note 3"))
            readToTheEnd()
            click("Add to $name")
            assertEquals(1, confirmed.get())
        }
    }

    @Test
    fun darkAndLightUseTheDesignTokens() {
        val before = shell("cmd uimode night").substringAfterLast(' ')
        for ((mode, colors) in listOf("yes" to DarkColors, "no" to LightColors)) {
            withSetting("cmd uimode night $mode", "cmd uimode night $before") {
                showSheet(text = "Walk", expiresIn = 60_000)
                compose.waitUntil(TIMEOUT) {
                    compose.onAllNodes(hasText("Add to Test") and isEnabled()).size() == 1
                }
                val approve = colorsOf(compose.onNodeWithText("Add to Test"))
                assertTrue("night $mode: approve", colors.draftFill in approve)
                val decline = colorsOf(compose.onNodeWithText("Don't add"))
                assertTrue("night $mode: sheet", colors.sheet in decline)
                assertTrue("night $mode: text", colors.ink in decline)
                assertFalse("night $mode: only the approve button is blue", colors.draftFill in decline)
                scenario!!.close()
                scenario = null
            }
        }
    }

    @Test
    fun ordinaryCardsNeverUseTheErrorColor() {
        launch()
        val text = mutableListOf<Pair<Color, Color>>()
        scenario!!.onActivity { activity ->
            activity.setContent {
                PlatformTheme {
                    val scheme = MaterialTheme.colorScheme
                    for (card in listOf(scheme.surface, scheme.surfaceContainer, scheme.surfaceContainerHigh)) {
                        text += contentColorFor(card) to scheme.onSurface
                    }
                }
            }
        }
        compose.waitUntil(TIMEOUT) { text.size >= 3 }
        for ((actual, expected) in text) assertEquals(expected, actual)
    }

    @Test
    fun theWordsMatchTheChange() {
        fun words(vararg kinds: ChangeKind) =
            ChangeWords(pending(kinds.map { ChangePreview(it, "Entry", emptyList()) }))
        val deletes = words(ChangeKind.DELETE, ChangeKind.DELETE)
        assertEquals("Delete 2 items from Test?", deletes.question)
        assertEquals("Delete 2 items from Test", deletes.approve)
        assertEquals("Don't delete", deletes.decline)
        assertEquals("Not deleted. Nothing was saved.", deletes.declined)
        val mixed = words(ChangeKind.CREATE, ChangeKind.DELETE)
        assertEquals("Save 2 changes to Test?", mixed.question)
        assertEquals("Save 2 changes to Test", mixed.approve)
        assertEquals("Don't save", mixed.decline)
        assertEquals("Saved to Test. You can undo this in Activity.", mixed.done)
        assertEquals("Change in Test", words(ChangeKind.UPDATE).approve)
    }

    @Test
    fun aBasicToolSaysThatItIsOne() = runBlocking<Unit> {
        val probe = install("probe-app")
        gateway.setAssistantAccess(probe.appId, AssistantAccess(change = true))
        launch()
        openCommand()
        click("Add Entry")
        typeInto("note", "Walk")
        typeInto("value", "30")
        clickRun()
        waitFor("Basic tool: Add Entry")
        approve("Add to Probe")
        waitFor("Added to Probe. You can undo this in Activity.", scroll = true)
        click("Activity")
        waitFor("Basic tool: Add Entry")
    }

    @Test
    fun theNextPageIsForgottenByTheNextRun() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(read = true))
        val entries = List(3) { arguments("note" to "Walk $it", "value" to it) }
        fixtures.save(gateway, quickLog, "entry", *entries.toTypedArray())
        launch()
        openCommand()
        click("Find Entry")
        typeInto("Most results", "2")
        clickRun()
        waitFor("Found 2 items. There are more.", scroll = true)
        clickBelow("Next page")
        waitFor("Found 1 item.", scroll = true)
        waitFor("Walk 0", scroll = true)

        clickRun()
        waitFor("Found 2 items. There are more.", scroll = true)
        waitFor("Walk 2", scroll = true)
        waitFor("Next page", scroll = true)
        typeInto("Note contains", "1")
        assertThrows(AssertionError::class.java) {
            compose.onNodeWithTag("command").performScrollToNode(hasText("Next page"))
        }
        clickRun()
        waitFor("Found 1 item.", scroll = true)
        waitFor("Walk 1", scroll = true)
    }

    @Test
    fun aHugeItemIsShortened() = runBlocking<Unit> {
        val probe = install("probe-app")
        gateway.setAssistantAccess(probe.appId, AssistantAccess(read = true))
        val fields = (1..2_000).map { "extra$it" to "x" }.toTypedArray()
        val huge = arguments("note" to "n".repeat(400), "value" to 1, *fields)
        fixtures.save(gateway, probe, "entry", huge)
        launch()
        openCommand()
        find()
        waitFor("100 more characters are not shown.", scroll = true)
        waitFor("1990 more fields are not shown.", scroll = true)
    }

    @Test
    fun aHangingToolIsExplained() = runBlocking<Unit> {
        val probe = install("probe-app")
        gateway.setAssistantAccess(probe.appId, AssistantAccess(change = true))
        launch()
        openCommand()
        click("stage_then_hang")
        clickRun()
        waitFor("Probe took too long and was stopped. Nothing was saved.", scroll = true)
    }

    @Test
    fun nothingCanBeApprovedWhileAnotherWindowIsInFront() {
        val confirmed = AtomicInteger()
        showSheet("x", expiresIn = 60_000, confirmed = confirmed)
        lateinit var cover: Dialog
        scenario!!.onActivity { cover = Dialog(it).apply { setTitle("In front"); show() } }
        val approve = compose.onNode(hasText("Add to Test"))
        repeat(20) {
            compose.mainClock.advanceTimeBy(100)
            Thread.sleep(50)
            approve.assertIsNotEnabled()
        }
        scenario!!.onActivity { cover.dismiss() }
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Add to Test") and isEnabled()).size() == 1 }
        assertEquals(0, confirmed.get())
    }

    @Test
    fun aValueThatIsTakenCanOnlyBeClosed() {
        val confirmed = AtomicInteger()
        val cancelled = AtomicInteger()
        val conflict = "Another Entry already has the same Day."
        showSheet("Walk", 60_000, confirmed, cancelled, conflict = conflict)
        waitFor("$conflict This can't be saved.")
        assertEquals(0, compose.onAllNodesWithText("Add to Test").size())
        click("Close")
        compose.waitUntil(TIMEOUT) { cancelled.get() == 1 }
        assertEquals(0, confirmed.get())
    }

    /** Opens the confirmation for a real change of Quick Log, closes it with [close] and checks that it is gone. */
    private fun cancels(close: () -> Unit) = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(change = true))
        val change = (gateway.callTool(quickLog.appId, "add_entry", arguments("note" to "Walk", "value" to 30))
            as ToolOutcome.NeedsConfirmation).change
        val cancelled = AtomicInteger()
        show(
            change,
            onConfirm = { runBlocking { gateway.confirm(change.changeId) } },
            onCancel = {
                runBlocking { gateway.cancel(change.changeId) }
                cancelled.incrementAndGet()
            },
        )
        // The buttons work only once the sheet has come to rest.
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Add to Quick Log") and isEnabled()).size() == 1 }
        close()
        compose.waitUntil(TIMEOUT) { cancelled.get() == 1 }
        // Nothing was saved, and nothing can save it later.
        val refusal = runCatching { gateway.confirm(change.changeId) }.exceptionOrNull() as Refusal
        assertEquals(RefusalCode.CHANGE_NOT_WAITING, refusal.code)
        assertEquals(0, gateway.activity().size)
    }

    @Test
    fun anAppThatCantBeReadKeepsNoOtherOutOfCommand() = runBlocking<Unit> {
        fillBoard(listOf("Broken"))
        install("quick-log")
        launch()
        openCommand()
        waitFor("Quick Log")
        waitFor("Add entry", scroll = true)
        assertEquals(0, compose.onAllNodesWithText("Broken").size())
    }

    private suspend fun install(name: String): InstalledApp =
        gateway.install(fixtures.reader.read(fixtures.packageOf(name).inputStream()))

    /** Only names, because the board shows an app without running it. */
    private suspend fun fillBoard(names: List<String> = BOARD) = RoomStore(app.database()).transaction { tx ->
        for (name in names) {
            tx.putApp(InstalledApp(name, "test.$name", name, "1", 1, "r1", "s", "{}", 0))
        }
        tx.setTiles(names.mapIndexed { i, name -> Tile(name, if (i == 0) TileSize.WIDE else TileSize.SMALL) })
    }

    private suspend fun tiles() = gateway.board().map { it.app.name to it.size }

    private fun tile(name: String) =
        compose.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode().boundsInRoot

    private fun launch(intent: Intent = Intent(context, MainActivity::class.java)) {
        scenario = ActivityScenario.launch(intent)
    }

    // A confirmation is a yes, so another app must not be able to tap it through its own window.

    private fun tapInSheet(text: String, flags: Int = 0) {
        val button = hasText(text) and hasClickAction() and isEnabled()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(button).size() == 1 }
        val at = compose.onNode(button).fetchSemanticsNode().boundsInWindow.center
        tapInFront(at.x, at.y, flags)
    }

    @Test
    fun aTouchThroughAnotherAppsWindowConfirmsNothing() {
        val confirmed = AtomicInteger()
        val cancelled = AtomicInteger()
        showSheet("Milk", expiresIn = 60_000, confirmed, cancelled)
        tapInSheet("Add to Test", MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        tapInSheet("Don't add", MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        Thread.sleep(300)
        assertEquals("a touch through an overlay confirmed", 0, confirmed.get())
        assertEquals(0, cancelled.get())
    }

    @Test
    fun controlTheSameTouchWithNothingOverItConfirms() {
        val confirmed = AtomicInteger()
        showSheet("Milk", expiresIn = 60_000, confirmed)
        tapInSheet("Add to Test")
        compose.waitUntil(TIMEOUT) { confirmed.get() == 1 }
    }

    @Test
    fun noKeyClosesTheConfirmationThroughItsHandle() {
        val cancelled = AtomicInteger()
        showSheet("Milk", expiresIn = 60_000, cancelled = cancelled)
        // The bar is there to see, and nothing can be done with it: it takes no focus and no click.
        compose.onNode(hasContentDescription("Drag handle")).assertExists()
        assertEquals(0, compose.onAllNodes(hasContentDescription("Drag handle") and hasClickAction()).size())
        assertEquals(0, cancelled.get())
    }

    /** Shows only the confirmation, which allows changes that would take long to make through an app. */
    private fun showSheet(
        text: String,
        expiresIn: Long,
        confirmed: AtomicInteger = AtomicInteger(),
        cancelled: AtomicInteger = AtomicInteger(),
        appName: String = "Test",
        fields: Int = 1,
        conflict: String? = null,
    ) {
        val shown = List(fields) { i ->
            PreviewField("Note $i", before = null, after = PreviewValue(ValueKind.TEXT, text), changed = true)
        }
        val preview = listOf(ChangePreview(ChangeKind.CREATE, "Entry", shown))
        val change = pending(preview, appName, expiresIn).copy(conflict = conflict)
        show(change, { confirmed.incrementAndGet() }, { cancelled.incrementAndGet() })
        waitFor(if (conflict == null) "Add to $appName" else "Close")
    }

    private fun show(change: PendingChange, onConfirm: () -> Unit, onCancel: () -> Unit) {
        launch()
        scenario!!.onActivity { activity ->
            activity.setContent { PlatformTheme { ConfirmSheet(change, onConfirm, onCancel) } }
        }
    }

    private fun pending(preview: List<ChangePreview>, appName: String = "Test", expiresIn: Long = 60_000) =
        PendingChange(
            changeId = "1", appId = "1", appName = appName, tool = UsedTool("Add", ToolProvider.APP),
            changes = emptyList(), preview = preview,
            expiresAt = SystemClock.elapsedRealtime() + expiresIn, revision = "1",
        )

    /** Runs with a phone-wide setting and always puts the old one back. */
    private fun withSetting(set: String, reset: String, test: () -> Unit) {
        shell(set)
        try {
            test()
        } finally {
            shell(reset)
        }
    }

    private fun shell(command: String): String = instrumentation.uiAutomation.executeShellCommand(command)
        .let { ParcelFileDescriptor.AutoCloseInputStream(it) }.use { it.readBytes().decodeToString().trim() }

    private fun colorsOf(node: SemanticsNodeInteraction): Set<Color> {
        val pixels = node.captureToImage().toPixelMap()
        return buildSet {
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) add(pixels[x, y])
        }
    }

    /** @param text what the button says, or what a screen reader says for an icon. */
    private fun click(text: String) {
        val button = (hasText(text) or hasContentDescription(text)) and hasClickAction() and isEnabled()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(button).size() > 0 }
        compose.onNode(button).performClick()
    }

    /** The screen under the sheet can have a button with the same words. */
    private fun clickInSheet(text: String) {
        val button = hasText(text) and hasClickAction() and isEnabled() and hasAnyAncestor(hasTestTag("remove"))
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(button).size() > 0 }
        compose.onNode(button).performClick()
    }

    private fun waitForButton(description: String) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasContentDescription(description) and hasClickAction()).size() == 1 }

    /** It is far down in Settings. */
    private fun openCommand() {
        click("You")
        click("Settings")
        waitFor("Command")
        compose.onNode(hasText("Command") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    /**
     * Run is the last thing in view, where the bar floats over the screen, and the keyboard of the field before may
     * still be up. A touch aimed at it can land on what lies over it, so it is pressed by its action, as Command is.
     */
    private fun clickRun() {
        val run = hasText("Run") and hasClickAction() and isEnabled()
        compose.onNodeWithTag("command").performScrollToNode(hasText("Run") and hasClickAction())
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(run).size() > 0 }
        compose.onNode(run).performSemanticsAction(SemanticsActions.OnClick)
    }

    /** Clicks something further down the Command screen. */
    private fun clickBelow(text: String) {
        val button = hasText(text) and hasClickAction()
        standsStill(button)
        click(text)
    }

    /**
     * Scrolls to a button, and waits until it is in full view and has stopped moving, with the keyboard. A tap on a
     * list that still scrolls only stops the scrolling. The keyboard can also open after the scrolling and cover the
     * button, which then stands still where nobody can tap it. A person scrolls again.
     */
    private fun standsStill(button: SemanticsMatcher) {
        var seen: Pair<androidx.compose.ui.geometry.Rect, Int?>? = null
        var since = 0L
        try {
            compose.waitUntil(TIMEOUT) {
                compose.onNodeWithTag("command").performScrollToNode(button)
                val hidden = compose.onNode(button).fetchSemanticsNode().let { it.boundsInWindow.height < it.size.height - 1 }
                if (hidden) compose.onNode(button).performScrollTo()
                val now = compose.onNode(button).fetchSemanticsNode().boundsInWindow to keyboardHeight()
                val at = android.os.SystemClock.uptimeMillis()
                if (hidden || now != seen) {
                    seen = now
                    since = at
                }
                at - since >= STILL_MILLIS
            }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("The button never stood still. Last at ${seen?.first}, keyboard ${seen?.second} px high", e)
        }
    }

    private fun keyboardHeight(): Int? {
        var height: Int? = null
        scenario?.onActivity { height = it.window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom }
        return height
    }

    private fun typeInto(label: String, text: String) {
        val field = hasSetTextAction() and hasText(label)
        compose.onNodeWithTag("command").performScrollToNode(field)
        compose.onNode(field).performTextInput(text)
    }

    /** The approve button works only after the end of the preview has been on screen. */
    private fun approve(button: String) {
        waitFor(button)
        readToTheEnd()
        click(button)
    }

    private fun readToTheEnd() =
        repeat(12) { compose.onNodeWithTag("changes").performTouchInput { swipeUp(durationMillis = 100) } }

    /** Runs the platform's find tool, whose choice is at the top of the screen. */
    private fun find() {
        compose.onNodeWithTag("command").performScrollToIndex(0)
        click("Find Entry")
        clickRun()
    }

    /** @param scroll also looks further down the Command screen, whose list only makes the rows in view. */
    private fun waitFor(text: String, scroll: Boolean = false) = try {
        compose.waitUntil(TIMEOUT) {
            if (scroll) try {
                compose.onNodeWithTag("command").performScrollToNode(hasText(text))
            } catch (_: AssertionError) {
                // Not there yet.
            }
            compose.onAllNodesWithText(text).size() > 0
        }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("\"$text\" never came. ${keyboard()}. On the screen: ${onScreen(scroll)}", e)
    }

    private fun keyboard(): String {
        var words = "No activity"
        scenario?.onActivity {
            val height = it.window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom
            words = "Keyboard $height px high, window ${if (it.hasWindowFocus()) "has" else "without"} focus"
        }
        return words
    }

    /** Every text there is, for the message of a test that fails. */
    private fun onScreen(scroll: Boolean): List<String> {
        fun texts() = compose.onAllNodes(SemanticsMatcher("has any text") { node ->
            SemanticsProperties.Text in node.config || SemanticsProperties.EditableText in node.config
        }).fetchSemanticsNodes(atLeastOneRootRequired = false).map { node ->
            (node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.let { "[${it.text}]" })).joinToString(" ")
        }
        if (!scroll) return texts()
        val list = compose.onNodeWithTag("command")
        list.performScrollToIndex(0)
        val top = texts()
        repeat(6) { list.performTouchInput { swipeUp(durationMillis = 100) } }
        return (top + texts()).distinct()
    }

    /** What only a screen reader is told, such as where the selected tile is now. */
    private fun waitForSaid(text: String) = compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasContentDescription(text)).size() > 0 }

    private fun waitForPart(text: String) = compose.waitUntil(TIMEOUT) {
        compose.onAllNodesWithText(text, substring = true).size() > 0
    }

    private fun SemanticsNodeInteractionCollection.size() =
        fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private fun keyboardVisible(): Boolean {
        var visible = false
        scenario!!.onActivity {
            visible = ViewCompat.getRootWindowInsets(it.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return visible
    }

    /** Waiting this way also moves the clock of the screen. Without it a tapped tile never gets to open its app. */
    private fun waitForPage(ready: suspend () -> Boolean) = compose.waitUntil(20_000) { runBlocking { ready() } }

    private suspend fun pageText() = inPage("document.body ? document.body.textContent : ''")

    private suspend fun inPage(script: String): String {
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        return page?.run(script).orEmpty()
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    private companion object {
        const val TIMEOUT = 20_000L
        /** About twenty frames. Shorter than a person's own wait before a tap. */
        const val STILL_MILLIS = 300L
        val BOARD = listOf("Life in Pixels", "Sound Diary", "Closet Agent for Every Season and Trip")
    }
}
