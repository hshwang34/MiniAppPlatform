package dev.miniapp.platform.ui.question

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the person reads before everything in an app is deleted. */
class RemoveQuestionTest {
    private fun lines(items: Int, icon: Boolean = false) = RemoveQuestion("a", "Quick Log", items, icon).lines

    @Test
    fun itSaysWhatIsDeletedAndThatItStaysDeleted() {
        assertEquals(
            listOf("Deletes its 12 saved items and its history. This can't be undone."),
            lines(12),
        )
        assertEquals("Deletes its 1 saved item and its history. This can't be undone.", lines(1).first())
        // There can still be a history of items that were deleted.
        assertEquals("Nothing is saved in it. Its history is deleted. This can't be undone.", lines(0).first())
    }

    @Test
    fun itTellsAboutAnIconThatOnlyThePersonCanTakeAway() {
        assertEquals("Its home screen icon stops working. You can remove it there.", lines(3, icon = true).last())
    }
}
