package dev.miniapp.platform

import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.design.PlatformTheme
import dev.miniapp.screens.HomeActions
import dev.miniapp.screens.HomeScreen
import dev.miniapp.screens.HomeState
import dev.miniapp.screens.HomeTile
import dev.miniapp.screens.TileButton
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A button in a widget saves something, so only a tap may press it. */
@RunWith(AndroidJUnit4::class)
class TileButtonTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val platform = TestPlatform()
    private val done = mutableListOf<String>()

    @After
    fun close() = platform.close()

    @Test
    fun holdingAWidgetsButtonArrangesAndDoesNotPressIt() = home {
        compose.onNodeWithContentDescription("Put in 5").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(listOf("arrange jar"), done)
    }

    @Test
    fun tappingAWidgetsButtonPressesItOnce() = home {
        compose.onNodeWithContentDescription("Put in 5").performClick()
        compose.waitForIdle()
        assertEquals(listOf("press jar five"), done)
    }

    private fun home(test: () -> Unit) = ActivityScenario.launch(MainActivity::class.java).use { scenario ->
        val five = TileButton("five", "Put in 5", left = 0.25f, top = 0.25f, width = 0.5f, height = 0.5f, round = 1f)
        val state = HomeState(listOf(HomeTile("jar", "Coin Jar", "3 saved items", whole = true, buttons = listOf(five))))
        val actions = HomeActions(
            open = { done += "open $it" }, access = {}, make = {}, discover = {}, history = {},
            arrange = { done += "arrange $it" }, select = {}, move = { _, _ -> }, resize = { _, _ -> },
            undoStep = {}, done = {}, press = { id, name -> done += "press $id $name" },
        )
        scenario.onActivity { it.setContent { PlatformTheme { HomeScreen(state, actions) { _, _ -> } } } }
        test()
    }
}
