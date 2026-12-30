package dev.miniapp.studio

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.design.PlatformTheme
import dev.miniapp.screens.Versions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Going from one version of a drawing to another. */
@RunWith(AndroidJUnit4::class)
class VersionsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /**
     * The empty test window has a title bar, which lies over whatever is at the top. Always light, also on a phone in
     * dark mode, where drawings are dimmed.
     */
    @Composable
    private fun InTheMiddle(content: @Composable () -> Unit) {
        val light = Configuration(LocalConfiguration.current).apply {
            uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_NO
        }
        CompositionLocalProvider(LocalConfiguration provides light) {
            PlatformTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), Alignment.Center) {
                    content()
                }
            }
        }
    }

    private fun picture(color: Color) = ImageBitmap(40, 40).also { image ->
        Canvas(image).drawRect(0f, 0f, 40f, 40f, Paint().also { it.color = color })
    }

    private fun middle(description: String): Color {
        val pixels = compose.onNodeWithContentDescription(description).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2]
    }

    @Test
    fun anotherVersionShowsItsOwnPictureInTheSamePlace() {
        var id by mutableStateOf("one")
        val pictures = mapOf("one" to picture(Color.Red), "two" to picture(Color.Green))
        compose.setContent { InTheMiddle { Loaded(id, "Shelf", Modifier.size(80.dp)) { pictures.getValue(id) } } }
        compose.waitForIdle()
        assertEquals(Color.Red, middle("Shelf"))
        id = "two"
        compose.waitForIdle()
        assertEquals(Color.Green, middle("Shelf"))
    }

    @Test
    fun theChosenVersionCanBeSeenOnDarkAndOnLightDrawings() {
        var at by mutableStateOf(0)
        var drawing by mutableStateOf(Color.Black)
        compose.setContent {
            InTheMiddle { Versions(2, at, { at = it }) { Box(Modifier.fillMaxSize().background(drawing)) } }
        }
        for (color in listOf(Color.Black, Color.White)) {
            drawing = color
            for (i in 0..1) {
                compose.onNodeWithContentDescription("Version ${i + 1}").performSemanticsAction(
                    SemanticsActions.OnClick,
                )
                compose.waitForIdle()
                compose.onNodeWithContentDescription("Version ${i + 1}").assertIsSelected()
                assertTrue("$color, chosen", changes("Version ${i + 1}") >= 1)
                assertEquals("$color, not chosen", 0, changes("Version ${2 - i}"))
            }
        }
    }

    /** How often dark and light change from the left side to the middle. A mark that can't be seen changes nothing. */
    private fun changes(description: String): Int {
        val pixels = compose.onNodeWithContentDescription(description).captureToImage().toPixelMap()
        val row = (1..pixels.width / 2).map { pixels[it, pixels.height / 2] }
        val dark = row.map { it.red + it.green + it.blue < 1.5f }
        return dark.zipWithNext().count { (a, b) -> a != b }
    }
}
