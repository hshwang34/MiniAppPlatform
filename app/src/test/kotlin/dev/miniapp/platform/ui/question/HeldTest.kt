package dev.miniapp.platform.ui.question

import org.junit.Assert.assertEquals
import org.junit.Test

/** The protection of a screen must outlast a question that lay over it and had the same. */
class HeldTest {
    @Test
    fun `it is set for the first and taken away only with the last`() {
        val calls = mutableListOf<Pair<String, Boolean>>()
        val held = Held<String> { key, on -> calls += key to on }
        held.take("window")
        // The question opens over the screen, and goes again.
        held.take("window")
        held.release("window")
        assertEquals(listOf("window" to true), calls)
        held.release("window")
        assertEquals(listOf("window" to true, "window" to false), calls)
        // Once more than was taken changes nothing, and each window counts for itself.
        held.release("window")
        held.take("other")
        assertEquals(listOf("window" to true, "window" to false, "other" to true), calls)
    }
}
