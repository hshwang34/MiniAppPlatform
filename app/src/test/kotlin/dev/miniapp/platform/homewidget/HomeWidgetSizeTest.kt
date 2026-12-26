package dev.miniapp.platform.homewidget

import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an app's widget page is told about a widget on the phone's home screen. */
class HomeWidgetSizeTest {
    @Test
    fun twoCellsAreSmallAndFourAreWide() {
        assertFalse(HomeWidgetSize(170, 136).wide)
        assertFalse(HomeWidgetSize(249, 136).wide)
        assertTrue(HomeWidgetSize(250, 136).wide)
        assertTrue(HomeWidgetSize(360, 176).wide)
    }

    @Test
    fun thePictureHasThePixelsOfTheWidget() {
        assertEquals(446 to 357, HomeWidgetSize(170, 136).pixels(2.625f))
    }

    @Test
    fun aHomeScreenThatClaimsAHugeOrNoSizeGetsAPictureAllTheSame() {
        assertEquals(HomeWidgetSize.MOST_PIXELS to 1, HomeWidgetSize(100_000, 0).pixels(3f))
        // Under test a bundle holds nothing, like one from a home screen that says nothing.
        assertEquals(HomeWidgetSize.USUAL, HomeWidgetSize.of(Bundle(), upright = true))
    }
}
