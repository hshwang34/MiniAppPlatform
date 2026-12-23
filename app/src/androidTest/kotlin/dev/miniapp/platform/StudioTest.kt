package dev.miniapp.platform

import android.content.Intent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dev.miniapp.core.AssistantAccess
import dev.miniapp.studio.connection.ScriptedBuilder
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** From a sentence to an installed app through the real checks and the real gateway. Only the builder is scripted. */
@RunWith(AndroidJUnit4::class)
class StudioTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = EntryPointAccessors.fromApplication(context, TestAccess::class.java)
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun removeEverything() {
        val packages = context.assets.list("").orEmpty()
        assumeTrue("Make a key first: node tools/keygen.mjs", "practice-1.miniapp" in packages)
        runBlocking { app.database().useWriterConnection { it.executeSQL("DELETE FROM apps") } }
    }

    @After
    fun close() {
        scenario?.close()
    }

    @Test
    fun aSentenceBecomesAnAppAndAChangeKeepsItsData() = runBlocking<Unit> {
        scenario = ActivityScenario.launch(Intent(context, MainActivity::class.java))
        tap("Make an app")
        say("My whole year as one picture")
        make(verb = "Install")
        waitFor("version 1, is on this phone")
        val installed = app.gateway().apps().single()
        assertEquals(ScriptedBuilder.APP_ID, installed.packageId)
        // The assistant starts without access, and the person allows it here.
        assertEquals(AssistantAccess(), app.gateway().assistantAccess(installed.appId))
        app.gateway().setAssistantAccess(installed.appId, AssistantAccess(read = true, change = true))
        TestPlatform().use {
            it.save(app.gateway(), installed, "day", arguments("date" to "2026-12-22", "mood" to "Calm"))
        }

        say("Add a note to each day")
        make(verb = "Update")
        waitFor("The assistant's access was turned off")
        val updated = app.gateway().apps().single()
        assertEquals(installed.appId, updated.appId)
        assertEquals(2, updated.versionCode)
        assertEquals(1, app.gateway().savedItems(updated.appId))

        // The Library keeps the conversation, for the next change.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitUntil(TIMEOUT) { shows("Made in Studio") }
        assertTrue(shows("Installed. Open to change it"))
    }

    private fun make(verb: String) {
        if (verb == "Install") tap("Use this layout")
        tap("Approve this draft")
        tap("Check and install")
        tap("$verb ${ScriptedBuilder.APP_NAME}")
    }

    private fun say(text: String) {
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasSetTextAction()).performTextInput(text)
        compose.onNodeWithContentDescription("Send").performClick()
    }

    private fun shows(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) = compose.waitUntil(TIMEOUT) {
        try {
            compose.onNodeWithTag("thread").performScrollToNode(hasText(text, substring = true))
            true
        } catch (_: AssertionError) {
            shows(text)
        }
    }

    private fun tap(text: String) {
        waitFor(text)
        val button = compose.onNode(hasText(text) and hasClickAction())
        compose.waitUntil(TIMEOUT) { runCatching { button.assertIsEnabled() }.isSuccess }
        button.performClick()
    }

    private companion object {
        const val TIMEOUT = 30_000L
    }
}
