package dev.miniapp.demo

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import dev.miniapp.screens.Design
import dev.miniapp.screens.Form
import dev.miniapp.screens.Glyph
import dev.miniapp.screens.Place
import dev.miniapp.screens.Reach
import dev.miniapp.screens.Stand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DemoTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val demo get() = rule.activity.demo
    private fun tap(text: String) = rule.onNodeWithText(text).performClick()
    private fun press(name: String) = rule.onNodeWithContentDescription(name).performClick()
    private fun waitFor(text: String) =
        rule.waitUntil(15_000) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    private fun go(place: Place) = rule.runOnUiThread { demo.goTo(place) }

    @Test fun anIdeaBecomesAnAppOnTheHomepage() {
        press("Make")
        rule.runOnUiThread {
            demo.type("Which of my plants needs water today?")
            demo.problemNext = true
        }
        press("Send")
        waitFor("On a shelf")
        tap("On a shelf")
        waitFor("They come first")
        tap("They come first")
        waitFor("Finish")
        tap("Finish")
        // The check finds something, and asks.
        waitFor("Bigger")
        tap("Bigger")
        waitFor("Put it on your homepage")
        tap("Put it on your homepage")
        waitFor("Thirsty Plants")
        rule.onNodeWithText("Thirsty Plants").assertIsDisplayed()
        rule.runOnIdle {
            val id = demo.home.tiles!!.last().id
            assertEquals(Screen.Home, demo.screen)
            assertEquals(Stand.FIRST, demo.designOf(id)?.stand)
            assertEquals(1.25f, demo.designOf(id)?.scale)
            assertNull("A new app starts without assistant access", demo.canRead[id])
            assertEquals(Reach.ONLY_YOU, demo.made.last().reach)
        }
    }

    @Test fun eachPlaceOpensAndBackLeadsHome() {
        for ((name, screen) in listOf("Playground" to Screen.Discover, "Make" to Screen.Make, "You" to Screen.You)) {
            if (name == "Make") press(name) else tap(name)
            rule.runOnIdle {
                assertEquals(screen, demo.screen)
                assertEquals(2, demo.stack.size)
            }
        }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle { assertEquals(Screen.Home, demo.screen) }
    }

    @Test fun aTileSaysWhatIsLeftToDo() {
        waitFor("2 hungry")
        waitFor("2 to drink")
        rule.runOnUiThread { demo.mark("pets", 1) }
        waitFor("1 hungry")
        rule.runOnUiThread { demo.mark("pets", 2) }
        waitFor("All done")
        rule.onNodeWithText("2 to drink").assertExists()
    }

    @Test fun aSearchWithNoResultOffersToMakeItOrAskForIt() {
        go(Place.DISCOVER)
        rule.runOnUiThread { demo.query = "tides at the beach" }
        waitFor("Nobody has made that yet")
        tap("Ask someone to make it")
        rule.runOnIdle {
            assertTrue(demo.requests.first().byYou)
            assertEquals("tides at the beach", demo.requests.first().text)
        }
        rule.runOnUiThread { demo.query = "water my plants" }
        waitFor("Thirsty Plants")
    }

    @Test fun anAppFromDiscoverStartsWithoutAssistantAccess() {
        rule.runOnUiThread { demo.go(Screen.Page("tea")) }
        waitFor("Get")
        tap("Get")
        rule.runOnIdle {
            assertEquals("tea", demo.home.tiles?.last()?.id)
            assertNull(demo.canRead["tea"])
            assertNull(demo.canChange["tea"])
        }
        waitFor("Open")
    }

    @Test fun aRemixIsAnAppOfItsOwn() {
        val original = SHARED.first { it.id == HERO }.design
        rule.runOnUiThread { demo.remix(HERO) }
        waitFor("Pets")
        tap("Pets")
        rule.onNodeWithText("On a shelf").performScrollTo().performClick()
        tap("Make it mine")
        waitFor("Put it on your homepage")
        rule.runOnIdle {
            val made = demo.home.tiles!!.last()
            assertEquals(Glyph.PET, demo.designOf(made.id)?.glyph)
            assertEquals(Form.SHELF, demo.designOf(made.id)?.form)
            assertEquals(original, demo.designOf(HERO))
        }
    }

    @Test fun partsThatShouldStayAreLeftAlone() {
        rule.runOnUiThread {
            demo.change("pets")
            val id = (demo.screen as Screen.Work).project
            demo.point(id, 0, 0.5f, 0.5f)
        }
        waitFor("Keep as it is")
        tap("Keep as it is")
        press("Done")
        val id = (demo.screen as Screen.Work).project
        val before = demo.projects.getValue(id).design
        rule.runOnUiThread { demo.say(id, "Surprise me") }
        rule.waitUntil(5_000) { demo.projects.getValue(id).versions.size == 2 }
        rule.runOnIdle {
            val after = demo.projects.getValue(id).design
            assertEquals(before.copy(ground = after.ground), after)
            assertNotEquals(before.ground, after.ground)
        }
    }

    @Test fun goingBackKeepsLaterVersions() {
        rule.runOnUiThread { demo.change("pets") }
        val id = (demo.screen as Screen.Work).project
        rule.runOnUiThread {
            demo.point(id, 0, 0.5f, 0.5f)
            demo.changePart(id, "Bigger")
            demo.changePart(id, "Another color")
            demo.showVersion(id, 0)
            demo.point(id, 0, 0.5f, 0.5f)
            demo.changePart(id, "Smaller")
        }
        rule.runOnIdle {
            assertEquals(4, demo.projects.getValue(id).versions.size)
            assertEquals(3, demo.projects.getValue(id).at)
        }
    }

    /** An app that is ready to be changed, and its ID. */
    private fun changing(): String {
        rule.runOnUiThread { demo.change("pets") }
        return (demo.screen as Screen.Work).project
    }
    private fun project(id: String) = demo.projects.getValue(id)
    private fun say(id: String, text: String) {
        rule.runOnUiThread { demo.say(id, text) }
        rule.waitUntil(5_000) { !project(id).thinking }
    }

    @Test fun anUnfamiliarWishIsAskedAboutAndChangesNothing() {
        val id = changing()
        val before = project(id).design
        say(id, "make it smell nice")
        rule.runOnIdle {
            assertEquals(before, project(id).design)
            assertEquals(1, project(id).versions.size)
            assertEquals(3, project(id).answers.size)
        }
        waitFor("They come first")
        tap("They come first")
        rule.waitUntil(5_000) { project(id).design.stand == Stand.FIRST }
    }

    @Test fun anIdeaWithoutKnownWordsIsAskedAboutFirst() {
        rule.runOnUiThread { demo.start("something for my stamps") }
        waitFor("My things")
        rule.onNodeWithText("My things").performScrollTo().performClick()
        waitFor("On a shelf")
        rule.runOnIdle { assertEquals(Glyph.SHIRT, project((demo.screen as Screen.Work).project).design.glyph) }
    }

    @Test fun stoppingPutsTheWordsBackInTheBox() {
        val id = changing()
        val before = project(id)
        rule.runOnUiThread {
            demo.answerMillis = 20_000
            demo.type("Make them bigger")
            demo.send()
        }
        rule.onNodeWithContentDescription("Stop").performClick()
        rule.runOnIdle {
            assertEquals(before, project(id))
            assertEquals("Make them bigger", demo.idea.typed)
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.runOnIdle { assertEquals(before.design, project(id).design) }
    }

    @Test fun wordsAboutAPartChangeOnlyThatPart() {
        val id = changing()
        val before = project(id).design
        rule.runOnUiThread { demo.point(id, null, 0.1f, 0.1f) }
        waitFor("Background")
        say(id, "make it blue")
        rule.runOnIdle { assertEquals(before.grounded(1), project(id).design) }
    }

    @Test fun aReminderGoesAwayWithItsVersion() {
        val id = changing()
        say(id, "Remind me in the evening")
        waitFor("Reminds you at 19:00")
        rule.runOnIdle { assertEquals(listOf("Reminds you at 19:00"), project(id).design.does) }
        rule.runOnUiThread { demo.say(id, "Put it back") }
        rule.runOnIdle {
            assertTrue(project(id).design.does.isEmpty())
            assertEquals(2, project(id).versions.size)
        }
    }

    @Test fun aPhotoGivesItsColorsButNotToAPartThatShouldStay() {
        val photo =
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
                eraseColor(android.graphics.Color.rgb(40, 90, 200))
            }
        val id = changing()
        rule.runOnUiThread {
            demo.point(id, null, 0.1f, 0.1f)
            demo.keepPart(id)
            demo.leavePart(id)
            demo.photo(photo)
            demo.send()
        }
        rule.waitUntil(5_000) { !project(id).thinking }
        rule.runOnIdle {
            val main = project(id).design.ownPaint!!.main
            assertTrue("The photo is blue", main.blue > main.red && main.blue > main.green)
            assertNull(project(id).design.ownGround)
        }
    }

    @Test fun nothingIsSharedUntilThePersonSendsIt() {
        rule.runOnUiThread { demo.go(Screen.Care("moon")) }
        waitFor("Share it")
        tap("Share it")
        waitFor("Everything you saved in it.")
        tap("The Playground")
        rule.runOnIdle { assertEquals(Reach.ONLY_YOU, demo.made.first { it.id == "moon" }.reach) }
        tap("Add to Playground")
        rule.runOnIdle {
            assertEquals(
                Reach.CHECKING,
                demo.made.first {
                    it.id == "moon"
                }.reach,
            )
            assertFalse(demo.found().any { it.id == "moon" })
        }
        rule.waitUntil(15_000) { demo.made.first { it.id == "moon" }.reach == Reach.DISCOVER }
        rule.runOnIdle { assertTrue(demo.found().any { it.id == "moon" }) }
        rule.runOnUiThread { demo.reach("moon", Reach.ONLY_YOU) }
        rule.runOnIdle { assertFalse(demo.found().any { it.id == "moon" }) }
    }

    @Test fun aFixGoesOutOnlyWhenSentAndCanBeUndone() {
        val before = rule.runOnUiThread<Design?> {
            demo.go(Screen.Care("pets"))
            demo.designOf("pets")
        }
        waitFor("See a fix")
        rule.onNodeWithText("See a fix").performScrollTo().performClick()
        waitFor("Send update")
        rule.runOnIdle { assertEquals(before, demo.designOf("pets")) }
        tap("Send update")
        waitFor("Pets are easier to tap")
        rule.runOnIdle {
            assertNotEquals(before, demo.designOf("pets"))
            assertEquals(7, demo.made.first { it.id == "pets" }.version)
        }
        rule.onNodeWithContentDescription("Go back to version 6").performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle { assertEquals(before, demo.designOf("pets")) }
    }

    @Test fun aNewPersonFindsAWayInFromEveryPlace() {
        rule.runOnUiThread { demo.empty() }
        waitFor("Look around")
        tap("Skip")
        waitFor("Nothing here yet")
        tap("You")
        waitFor("Make an app")
        press("Make")
        waitFor("What do you want to make?")
    }

    @Test fun theAssistantSavesAtOnceAndUndoPutsItBack() {
        rule.runOnUiThread { demo.talk() }
        rule.waitUntil(15_000) { demo.today == 1 }
        rule.waitUntil(15_000) { demo.assistant == null }
        rule.onNodeWithContentDescription("Undo. Set today to good, Life in Pixels").performClick()
        rule.runOnIdle {
            assertNull(demo.today)
            assertEquals(true, demo.history.single().undone)
        }
    }

    @Test fun undoBringsBackTheEarlierMood() {
        rule.runOnUiThread {
            demo.setMood(3)
            demo.setMood(0)
            demo.undo()
        }
        rule.runOnIdle { assertEquals(3, demo.today) }
    }

    @Test fun withoutAccessTheAssistantChangesNothing() {
        rule.runOnUiThread {
            demo.canChange[LIFE] = false
            demo.talk()
        }
        waitFor("I can't change Life in Pixels")
        rule.runOnIdle {
            assertNull(demo.today)
            assertEquals(0, demo.history.size)
        }
    }
}
