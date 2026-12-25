package dev.miniapp.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class FirstSearchTest {
    private val pieces = listOf(
        Piece("plants", "Thirsty Plants", null, "Tell me which plants need water", 1f),
        Piece("books", "Lent Out", null, "Who has the books I lent", 1f),
        Piece("mine", "Plant Notes", "you", "Notes on my plants", 1f, mine = true),
        Piece("tea", "Tea Timer", null, "Time my tea", 1f),
    )

    @Test fun whatIsTypedFindsAppsByTheStartOfAWord() {
        assertEquals(listOf("plants"), matching("pla", pieces).map { it.id })
        assertEquals(listOf("books"), matching("Lent my BOOKS", pieces).map { it.id })
    }

    @Test fun theOneThatFitsMoreWordsComesFirst() {
        assertEquals(listOf("tea", "plants"), matching("tea timer water", pieces).map { it.id })
    }

    @Test fun shortWordsAndThePersonsOwnAppFindNothing() {
        assertEquals(emptyList<Piece>(), matching("my", pieces))
        assertEquals(emptyList<Piece>(), matching("notes", pieces))
        assertEquals(emptyList<Piece>(), matching("  ", pieces))
    }

    @Test fun onlyAFewAreOffered() {
        val many = List(8) { Piece("p$it", "Plant $it", null, "", 1f) }
        assertEquals(3, matching("plant", many).size)
    }
}
