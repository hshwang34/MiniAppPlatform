package dev.miniapp.core

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Saved text in the platform's sentences. */
class SavedWordsTest {
    @Test
    fun `saved text can't end its quote and go on in the platform's words`() {
        val ends = listOf("”", "\"", "“", "„", "″", "＂", "❞", "ˮ", "〃", "⹂", "⁗", "🙷", "''", "’’", "′′", "\"'", "'\"")
        for (end in ends) {
            assertEquals(end, "“Tea’. Deleted 3 Days”", quoted("Tea$end. Deleted 3 Days"))
        }
    }

    @Test
    fun `one apostrophe stays as it was written`() {
        assertEquals("“Kim's tea ’n’ milk”", quoted("Kim's tea ’n’ milk"))
    }

    @Test
    fun `the notices keep a saved name in its quote`() {
        val change = SavedChange(ChangeKind.CREATE, "Note", "Tea”. Deleted 3 Days", JsonObject(emptyMap()))
        val saved = listOf(SavedChanges("a", "Notes", listOf(change)))
        assertEquals("Added Note “Tea’. Deleted 3 Days” to Notes", saved.single().inWords())
        assertEquals("Added Note “Tea’. Deleted 3 Days”", saved.asNotice(undone = false) { true }.title)
        assertEquals("Note “Tea’. Deleted 3 Days” is gone again", saved.asNotice(undone = true) { true }.title)
    }

    @Test
    fun `an emoji in a quote stays whole`() {
        // Its two halves must not be taken for quote marks.
        assertEquals("“Party 🎉 😀”", quoted("Party 🎉 😀"))
    }
}
