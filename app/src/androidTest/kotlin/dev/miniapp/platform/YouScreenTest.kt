package dev.miniapp.platform

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.core.AssistantAccess
import dev.miniapp.screens.Licenses
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** You and what lies behind it: the settings, the licenses and what the assistant may do with each app. */
@RunWith(AndroidJUnit4::class)
class YouScreenTest : AppOnScreen() {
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
        compose.onNodeWithContentDescription("Follow Ana").performScrollTo().performSemanticsAction(
            SemanticsActions.OnClick,
        )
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
        compose.onNode(hasText("Quick Log") and hasClickAction()).performScrollTo().performSemanticsAction(
            SemanticsActions.OnClick,
        )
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
            listOf(true, true, false),
            BOARD.map { gateway.assistantAccess(it).change },
        )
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
}
