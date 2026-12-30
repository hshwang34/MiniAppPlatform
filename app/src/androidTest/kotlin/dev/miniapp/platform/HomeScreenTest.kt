package dev.miniapp.platform

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.TileSize
import dev.miniapp.core.ToolOutcome
import dev.miniapp.design.PlatformTheme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The board of the homepage: what its tiles show, and arranging and removing them. */
@RunWith(AndroidJUnit4::class)
class HomeScreenTest : AppOnScreen() {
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
        assertTrue(
            "the app's own words are in it",
            (0 until picture.width step 3).any { x ->
                (0 until picture.height step 3).any { y -> picture.getColor(x, y).luminance() < 0.2f }
            },
        )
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
        assertEquals(
            emptyList<String>(),
            File(context.noBackupFilesDir, "last-screens/${quickLog.appId}").list().orEmpty().filter { it != "draft" },
        )
    }

    @Test
    fun theBoardShowsOneWideTileAboveTwoSmallOnes() = runBlocking<Unit> {
        fillBoard()
        launch()
        waitFor("Sound Diary")
        val (wide, left, right) = BOARD.map(::tile)
        assertTrue(
            "$wide is not as wide as both of $left and $right",
            wide.left == left.left && abs(wide.right - right.right) <= 1,
        )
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
        assertEquals(
            listOf("Sound Diary" to TileSize.WIDE, BOARD[0] to TileSize.WIDE, BOARD[2] to TileSize.SMALL),
            tiles(),
        )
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

    /** Studio knows an app by the ID in its package. The platform's own ID for it means nothing there. */
    @Test
    fun changeNamesTheAppAsStudioKnowsIt() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        val asked = CopyOnWriteArrayList<Intent>()
        val studio = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != "dev.miniapp.action.STUDIO") return null
                asked += intent
                // Answered here, so Studio itself doesn't open.
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        launch()
        waitFor("Quick Log")
        compose.onNode(hasText("Quick Log") and hasClickAction()).performTouchInput { longClick() }
        instrumentation.addMonitor(studio)
        try {
            click("Change")
            compose.waitUntil(TIMEOUT) { asked.isNotEmpty() }
        } finally {
            instrumentation.removeMonitor(studio)
        }
        assertEquals(quickLog.packageId, asked.single().getStringExtra("change"))
        assertEquals("Quick Log", asked.single().getStringExtra("changeName"))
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
        assertEquals(
            listOf("Access", "Move earlier", "Make wide", "Change", "Remove"),
            node().config[SemanticsActions.CustomActions].map { it.label },
        )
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
        fixtures.save(
            gateway,
            quickLog,
            "entry",
            arguments("note" to "Tea", "value" to 1),
            arguments("note" to "Milk", "value" to 2),
        )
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
        val actions = compose.onNode(hasText("Sound Diary") and hasClickAction())
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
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

    private fun tile(name: String) =
        compose.onNode(hasText(name) and hasClickAction()).fetchSemanticsNode().boundsInRoot

    /** What only a screen reader is told, such as where the selected tile is now. */
    private fun waitForSaid(text: String) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasContentDescription(text)).size() > 0 }
}
