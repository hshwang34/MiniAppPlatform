package dev.miniapp.platform.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the person reads before everything in an app is deleted. */
class RemoveQuestionTest {
    private fun lines(items: Int, icon: Boolean = false) = RemoveQuestion("a", "Quick Log", items, icon).lines

    @Test
    fun itSaysWhatIsDeletedAndThatItStaysDeleted() {
        assertEquals(
            listOf("Everything saved in it is deleted: 12 items and their history. This can't be undone.", "If you add it again later, it starts empty."),
            lines(12),
        )
        assertEquals("Everything saved in it is deleted: 1 item and its history. This can't be undone.", lines(1).first())
        // There can still be a history of items that were deleted.
        assertEquals("Everything saved in it is deleted. It has no items now, and its history goes too. This can't be undone.", lines(0).first())
    }

    @Test
    fun itTellsAboutAnIconThatOnlyThePersonCanTakeAway() {
        assertEquals("Its icon on your home screen stops working. You can take it away there.", lines(3, icon = true).last())
    }
}
