package dev.miniapp.demo

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import dev.miniapp.screens.FirstStep
import dev.miniapp.screens.Reach
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class FirstLaunchTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val demo get() = rule.activity.demo
    private val first get() = demo.first!!
    private fun tap(text: String) = rule.onNodeWithText(text).performClick()
    private fun waitFor(text: String) =
        rule.waitUntil(15_000) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    /** The keyboard pushes the page up when it opens, and a tap on something that moves can miss it. */
    private fun tapOnceStill(text: String) {
        var before: Rect? = null
        rule.waitUntil(15_000) {
            Thread.sleep(100)
            val now = rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
            (now == before && !now.isEmpty).also { before = now }
        }
        tap(text)
    }
    private fun back() = rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

    @Before fun arrive() {
        rule.runOnUiThread { demo.empty() }
        waitFor("Look around")
    }

    /** Makes the first app and stops where it is ready to be tried. */
    private fun make(): String {
        rule.runOnUiThread {
            first.look()
            first.idea(0)
        }
        waitFor("Let's make yours")
        tap("Make it")
        waitFor("On a shelf")
        rule.onNodeWithText("On a shelf").performScrollTo().performClick()
        waitFor("By color")
        tap("By color")
        waitFor("Finish")
        tap("Finish")
        waitFor("Try it")
        tap("Try it")
        waitFor("Put it on my homepage")
        return first.app!!
    }

    @Test fun aNewPersonGoesFromTheGalleryToTheirOwnAppInIt() {
        tap("Look around")
        waitFor("Tap one you like")
        rule.runOnUiThread { first.open("plants") }
        waitFor("Put it on my homepage")
        tap("Put it on my homepage")
        waitFor("Is something missing?")
        waitFor("Who walked the dog today")
        val mine = make()
        tap("Put it on my homepage")
        waitFor("You can also just ask")
        tap("Go on")
        waitFor("The Playground")
        rule.onNodeWithText("The Playground").performScrollTo().performClick()
        rule.onNodeWithContentDescription("The name others see").performScrollTo().performTextReplacement("Robin")
        tapOnceStill("Add to Playground")
        waitFor("We're checking it now")
        rule.runOnIdle {
            assertEquals(Reach.CHECKING, demo.made.single().reach)
            assertTrue(first.pieces().any { it.id == mine && it.mine })
        }
        waitFor("It's in the Playground")
        tap("Go to my homepage")
        rule.runOnIdle {
            assertNull(demo.first)
            assertEquals(Screen.Home, demo.screen)
            assertEquals(listOf("plants", mine), demo.home.tiles!!.map { it.id })
            assertEquals(Reach.DISCOVER, demo.made.single().reach)
        }
        rule.onNodeWithText("Describe your own").performScrollTo().assertIsDisplayed()
    }

    @Test fun skippingAnywhereLandsOnTheHomepage() {
        tap("Skip")
        rule.runOnIdle {
            assertNull(demo.first)
            assertEquals(Screen.Home, demo.screen)
        }
        waitFor("Nothing here yet")
    }

    @Test fun skippingKeepsWhatWasStarted() {
        rule.runOnUiThread {
            first.look()
            first.idea(1)
        }
        waitFor("Make it")
        tap("Make it")
        waitFor("On a shelf")
        tap("Skip")
        rule.runOnIdle {
            assertNull(demo.first)
            assertEquals(1, demo.projects.size)
        }
        rule.onNodeWithContentDescription("Make").performClick()
        waitFor("Drafts")
        rule.onNodeWithText("Lent Out").assertIsDisplayed()
    }

    @Test fun skippingWhileItIsBuiltStillBringsTheApp() {
        rule.runOnUiThread {
            first.look()
            first.idea(0)
        }
        waitFor("Make it")
        tap("Make it")
        waitFor("On a shelf")
        rule.onNodeWithText("On a shelf").performScrollTo().performClick()
        waitFor("By color")
        tap("By color")
        waitFor("Finish")
        tap("Finish")
        tap("Skip")
        rule.waitUntil(15_000) { demo.made.size == 1 }
        rule.runOnIdle { assertEquals("Dog Walks", demo.home.tiles!!.single().name) }
    }

    @Test fun somethingCloseComesForwardButTheirOwnIsStillAChoice() {
        rule.runOnUiThread {
            first.look()
            first.search("count my coffee")
        }
        waitFor("Coffee Count might fit")
        tap("Make my own")
        // Nobody looked whether someone made it, so the app doesn't say that nobody did.
        waitFor("Let's make yours")
        rule.onNodeWithText("Nobody has made that yet").assertDoesNotExist()
        rule.runOnIdle { assertEquals("Count my coffee", first.words) }
    }

    @Test fun backGoesOneStepBackAndNeverOutOfTheApp() {
        rule.runOnUiThread {
            first.look()
            first.search("stamps from every country")
        }
        rule.runOnIdle { assertEquals(FirstStep.GAP, first.step) }
        back()
        rule.runOnIdle { assertEquals(FirstStep.LOOK, first.step) }
        back()
        rule.runOnIdle { assertEquals(FirstStep.ARRIVE, first.step) }
        back()
        rule.runOnIdle {
            assertNull(demo.first)
            assertEquals(Screen.Home, demo.screen)
        }
    }

    @Test fun theAssistantAsksBeforeItLooksAndNoMeansNo() {
        val app = make()
        tap("Put it on my homepage")
        waitFor("“Who's up next in Dog Walks?”")
        rule.runOnIdle { assertNull("A new app starts without assistant access", demo.canRead[app]) }
        tap("“Who's up next in Dog Walks?”")
        waitFor("Not now")
        tap("Not now")
        rule.runOnIdle { assertNull(demo.canRead[app]) }
        rule.onNodeWithText("2 up next: Ben and Cleo.").assertDoesNotExist()
    }

    @Test fun onceItMayLookTheAssistantAnswersFromTheApp() {
        val app = make()
        rule.runOnUiThread { demo.mark(app, 1) }
        tap("Put it on my homepage")
        waitFor("“Who's up next in Dog Walks?”")
        tap("“Who's up next in Dog Walks?”")
        waitFor("You may look")
        tap("You may look")
        waitFor("1 up next: Cleo.")
        rule.runOnIdle {
            assertEquals(true, demo.canRead[app])
            assertNull("Reading is not changing", demo.canChange[app])
        }
    }

    @Test fun nothingIsPublicUnlessThePersonChoosesIt() {
        make()
        tap("Put it on my homepage")
        waitFor("Go on")
        tap("Go on")
        waitFor("Keep it private")
        rule.onNodeWithText("The Playground").performScrollTo().performClick()
        rule.onNodeWithText("Add to Playground").assertIsNotEnabled()
        tap("Keep it private")
        rule.runOnIdle {
            assertNull(demo.first)
            assertEquals(Reach.ONLY_YOU, demo.made.single().reach)
            assertEquals("", demo.myName)
            assertFalse(demo.found().any { it.yours })
        }
    }

    @Test fun leavingTheCountTakesEffectAtOnce() {
        rule.runOnUiThread {
            first.look()
            first.open("plants")
        }
        waitFor("Leave me out")
        rule.onNodeWithText("Leave me out").performScrollTo().performClick()
        rule.runOnIdle {
            assertFalse(demo.countUse)
            assertNotNull(demo.first)
        }
        waitFor("Count me in")
    }
}
