package dev.miniapp.studio

import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.Picture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A part that was picked in the large drawing must not stay on the message box once that drawing is left. */
class PickedPartTest {
    private val drafts = listOf(
        BuilderEvent.Draft(
            id = 1,
            version = "v1",
            name = "Year",
            description = "A year in days.",
            screens = listOf(
                BuilderEvent.DraftScreen(
                    "year",
                    "Your year",
                    Picture("f_year", 390, 844, "The year"),
                    listOf(BuilderEvent.DraftPart("p1", 10, 10, 100, 40)),
                ),
            ),
        ),
    )

    @Test
    fun `the next words are about the part while the large drawing is in view`() {
        val shown = shown(drafts, null, "year", "p1")!!.inView(closer = true)
        assertEquals("p1", shown.part?.id)
        assertEquals(About("v1", "year", "p1"), shown.about(closer = true))
    }

    @Test
    fun `back in the chat or under something to decide no part is attached`() {
        val shown = shown(drafts, null, "year", "p1")!!.inView(closer = false)
        assertNull(shown.part)
        assertEquals("the drawing is still the one in front", "v1", shown.draft.version)
        assertEquals(About("v1", null, null), shown.about(closer = false))
    }
}
