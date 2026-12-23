package dev.miniapp.studio

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DictationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val host by lazy { StudioHost(compose).also { it.show() } }

    private fun dictate() {
        host.waitFor("What do you want to make?")
        compose.onNodeWithContentDescription("Dictate").performClick()
    }

    @After
    fun close() = host.close()

    @Test
    fun dictatedWordsCanBeEditedAndAreNeverSentByThemselves() = with(host) {
        type("My year.")
        dictate()
        waitFor("Your voice stays on this phone")
        dictation.hear("one square a day")
        waitFor("one square a day")
        // Nothing unfinished can be sent.
        compose.onNodeWithContentDescription("Send").assertDoesNotExist()

        tap("Stop dictating")
        compose.waitUntil(StudioHost.TIMEOUT) { typed() == "My year. one square a day" }
        type("!")
        assertTrue(typed().contains("!"))
        waitFor("What do you want to make?")
        compose.onNodeWithContentDescription("Send").assertIsEnabled()
        Unit
    }

    @Test
    fun aServiceThatMaySendTheVoiceAwaySaysSo() = with(host) {
        dictation.service = SpeechService.PHONE
        dictate()
        waitFor("may send your voice")
        Unit
    }

    @Test
    fun withoutASpeechServiceTypingStillWorks() = with(host) {
        dictation.service = null
        dictation.allowed = false
        dictate()
        waitFor("no speech service")
        // The microphone is not asked for when it would be of no use.
        assertEquals(0, system.asked)
        type("My year")
        assertEquals("My year", typed())
    }

    @Test
    fun aRefusedMicrophoneSaysWhereToAllowIt() = with(host) {
        dictation.allowed = false
        dictate()
        waitFor("The microphone isn't allowed")
        compose.onNodeWithContentDescription("Dictate").assertIsDisplayed()
        assertEquals(1, system.asked)
        assertFalse(shows("Stop dictating"))
        type("My year")
        assertEquals("My year", typed())
    }

    @Test
    fun anAllowedMicrophoneStartsAtOnce() = with(host) {
        dictation.allowed = false
        system.microphone = true
        dictate()
        waitFor("Stop dictating")
        Unit
    }

    @Test
    fun leavingStopsTheMicrophoneAndKeepsTheWords() = with(host) {
        dictate()
        dictation.hear("one square a day")
        waitFor("one square a day")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(DictationState.Off, dictation.state.value)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitUntil(StudioHost.TIMEOUT) { typed() == "one square a day" }
    }
}
