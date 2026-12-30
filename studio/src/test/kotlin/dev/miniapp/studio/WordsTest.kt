package dev.miniapp.studio

import dev.miniapp.screens.firstSentence
import dev.miniapp.screens.toolWords
import org.junit.Assert.assertEquals
import org.junit.Test

class WordsTest {
    @Test fun `a card shows the first sentence of a longer wish`() {
        assertEquals(
            "My year as squares, one for each day.",
            firstSentence(" My year as squares, one for each day. In the evening I pick one."),
        )
        assertEquals("Count version 1.5 of my tea", firstSentence("Count version 1.5 of my tea"))
        assertEquals("", firstSentence("  "))
    }

    @Test fun `a tool without a title still reads as words`() {
        assertEquals("Add book", toolWords("add_book"))
        assertEquals("Find Book", toolWords("Find Book"))
        assertEquals("Total spent", toolWords("Total spent"))
    }
}
