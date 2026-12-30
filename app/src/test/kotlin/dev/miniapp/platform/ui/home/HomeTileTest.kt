package dev.miniapp.platform.ui.home

import dev.miniapp.core.BoardApp
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.TileSize
import dev.miniapp.core.WidgetButton
import dev.miniapp.screens.TileButton
import dev.miniapp.screens.TileStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a tile on Home says about its app. */
class HomeTileTest {
    private val tile = BoardApp(
        InstalledApp("a", "test.a", "Days", "1", 1, "r", "s", "{}", installedAt = 1),
        TileSize.WIDE,
        savedItems = 2,
    )

    private fun line(label: String?) = tile.asTile(WidgetFace(TileStatus.READY, label = label), false, null).line

    @Test
    fun whatTheWidgetSaysIsWorthMoreThanHowMuchIsSaved() {
        assertEquals("Today is empty", line(" Today is empty "))
        assertEquals("2 saved items", line("  "))
        assertEquals("2 saved items", line(null))
        assertEquals("2 saved items", tile.asTile(null, false, null).line)
    }

    @Test
    fun aLineThatStandsInPlaceOfThePictureIsNotSaidTwice() {
        assertTrue(tile.asTile(null, inWords = true, pressed = null).lineAbove)
        assertFalse(tile.asTile(null, inWords = false, pressed = null).lineAbove)
        assertFalse("a widget has a picture", tile.asTile(WidgetFace(TileStatus.STARTING), true, null).lineAbove)
    }

    @Test
    fun theTileHasTheButtonsAndTheStateOfItsWidget() {
        val button = WidgetButton("done", "Mark today", 0.1f, 0.2f, 0.3f, 0.4f, 0.5f)
        val shown = tile.asTile(WidgetFace(TileStatus.CHANGED, buttons = listOf(button)), false, pressed = "done")
        assertEquals(listOf(TileButton("done", "Mark today", 0.1f, 0.2f, 0.3f, 0.4f, 0.5f)), shown.buttons)
        assertEquals("done", shown.pressed)
        assertEquals(TileStatus.CHANGED, shown.status)
        assertTrue(shown.wide)
    }
}
