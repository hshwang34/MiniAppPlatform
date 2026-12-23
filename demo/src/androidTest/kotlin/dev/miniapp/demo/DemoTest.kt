package dev.miniapp.demo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class DemoTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val demo get() = rule.activity.demo
    private fun tap(text: String) = rule.onNodeWithText(text).performClick()
    private fun waitFor(text: String) = rule.waitUntil(15_000) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Test fun anIdeaBecomesAnAppOnTheHomepage() {
        tap("Make an app")
        rule.runOnUiThread { demo.type("Which of my plants needs water today?"); demo.problemNext = true }
        rule.onNodeWithContentDescription("Send").performClick()
        waitFor("Tap to mark it"); tap("Tap to mark it")
        waitFor("Use this layout"); tap("Use this layout")
        waitFor("Show only the thirsty ones"); tap("Show only the thirsty ones")
        rule.runOnUiThread { demo.fix() }
        rule.waitUntil(15_000) { demo.screen == Screen.Access(PLANTS, justMade = true) }
        rule.runOnUiThread { demo.open(PLANTS); demo.back() }
        rule.runOnIdle { assertEquals(Screen.Home, demo.screen) }
        waitFor("Thirsty Plants")
        rule.onNodeWithText("Thirsty Plants").assertIsDisplayed()
    }

    @Test fun theAssistantSavesAtOnceAndUndoPutsItBack() {
        rule.runOnUiThread { demo.talk() }
        rule.waitUntil(15_000) { demo.today == 1 }
        rule.waitUntil(15_000) { demo.assistant == null }
        rule.onNodeWithContentDescription("Undo. Set today to good, Life in Pixels").performClick()
        rule.runOnIdle { assertNull(demo.today); assertEquals(true, demo.history.single().undone) }
    }

    @Test fun undoBringsBackTheEarlierMood() {
        rule.runOnUiThread { demo.setMood(3); demo.setMood(0); demo.undo() }
        rule.runOnIdle { assertEquals(3, demo.today) }
    }

    @Test fun withoutAccessTheAssistantChangesNothing() {
        rule.runOnUiThread { demo.canChange[LIFE] = false; demo.talk() }
        waitFor("I can't change Life in Pixels")
        rule.runOnIdle { assertNull(demo.today); assertEquals(0, demo.history.size) }
    }

    @Test fun aGalleryAppCanBeTriedWithoutKeepingIt() {
        tap("Make an app"); tap("Tea Timer"); tap("Try it first")
        waitFor("You're trying it with sample days. Nothing is kept.")
        rule.runOnIdle { assertEquals(5, demo.home.tiles?.size) }
    }
}
