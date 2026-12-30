package dev.miniapp.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerLinesTest {
    @Test
    fun anOrdinaryAnswerStaysAsItIs() {
        assertEquals(
            listOf("Two walks:", "", "- Lake, 30 minutes 👨‍👩‍👧", "- Hill") to false,
            answerLines("Two walks:\r\n\r\n- Lake, 30 minutes 👨‍👩‍👧\n- Hill\n"),
        )
    }

    @Test
    fun nothingInAnAnswerIsHidden() {
        val (lines, more) = answerLines("Paid\u202E100\nto\u200B Mia\u2028now")
        assertEquals(listOf("Paid⟦U+202E⟧100", "to⟦U+200B⟧ Mia⟦U+2028⟧now"), lines)
        assertFalse(more)
    }

    @Test
    fun anAnswerCantFillThePanelWithoutEnd() {
        val (lines, more) = answerLines("Saved." + "\n".repeat(500) + "Nothing was saved.")
        assertEquals(MAX_ANSWER_LINES, lines.size)
        assertEquals("Saved.", lines.first())
        assertTrue(more)

        val (one, cut) = answerLines("x".repeat(MAX_ANSWER - 1) + "😀😀")
        assertEquals("not half of a character", "x".repeat(MAX_ANSWER - 1), one.single())
        assertTrue(cut)
    }
}
