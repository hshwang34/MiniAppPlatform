package dev.miniapp.platform.ui

import dev.miniapp.core.Actor
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.ChangeLabel
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.SavedChange
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ActivityWordsTest {
    private val receipt = ReceiptSummary(
        "c1", "a1", "Notes", Actor.TOUCH, null, listOf(ChangeLabel(ChangeKind.CREATE, "Note"), ChangeLabel(ChangeKind.DELETE, "Day")), 0, null, null,
    )

    private fun saved(kind: ChangeKind, title: String, name: String?) = SavedChange(kind, title, name, JsonObject(emptyMap()))

    @Test
    fun aChangeSaysWhatItWasAbout() = assertEquals(
        listOf("Added Note “tea”", "Deleted Day"),
        receipt.inWords(listOf(saved(ChangeKind.CREATE, "Note", "tea"), saved(ChangeKind.DELETE, "Day", null))),
    )

    @Test
    fun aNameCantLookLikeThePlatformsOwnWords() {
        val words = receipt.inWords(listOf(saved(ChangeKind.CREATE, "Note", "Walk” · Undone"), saved(ChangeKind.DELETE, "Day", null))).first()
        assertEquals("the quote ends where the name ends: $words", words.length - 1, words.indexOf('”'))
    }

    @Test
    fun withoutNamesTheKindOfItemIsStillThere() {
        assertEquals(listOf("Added Note", "Deleted Day"), receipt.inWords(null))
        assertEquals("never a name beside the wrong change", listOf("Added Note", "Deleted Day"), receipt.inWords(listOf(saved(ChangeKind.CREATE, "Note", "tea"))))
    }
}
