package dev.miniapp.harness.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search was developed in Python. This one has to answer the same. */
class PythonSearchTest {
    private val python = PythonSearch(
        checkNotNull(javaClass.getResourceAsStream("/search-golden.json")).use { it.readBytes().decodeToString() },
        checkNotNull(javaClass.getResourceAsStream("/search-golden.f32")).use { it.readBytes() },
    )

    @Test fun `reads the same words from a text`() {
        assertTrue(python.words.size > 20)
        for ((text, words) in python.words) assertEquals(text, words, Words.of(text))
    }

    @Test fun `puts all tools in the same order`() {
        assertTrue(python.answered.count() > 30)
        for (answered in python.answered) {
            assertEquals(
                "${answered.asked.said} after ${answered.asked.calledBefore}",
                answered.tools,
                python.here(answered),
            )
        }
    }
}
