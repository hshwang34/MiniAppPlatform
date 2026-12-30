package dev.miniapp.platform.ui.activity

import dev.miniapp.core.Actor
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.ChangeLabel
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.SavedChange
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ActivityWordsTest {
    private val receipt = ReceiptSummary(
        "c1", "a1", "Notes", Actor.TOUCH, null,
        listOf(
            ChangeLabel(ChangeKind.CREATE, "Note"),
            ChangeLabel(ChangeKind.DELETE, "Day"),
        ),
        0, null, null,
    )

    private fun saved(kind: ChangeKind, title: String, name: String?) =
        SavedChange(kind, title, name, JsonObject(emptyMap()))

    @Test
    fun aChangeSaysWhatItWasAbout() = assertEquals(
        listOf("Added Note “tea”", "Deleted Day"),
        receipt.inWords(listOf(saved(ChangeKind.CREATE, "Note", "tea"), saved(ChangeKind.DELETE, "Day", null))),
    )

    @Test
    fun aNameCantLookLikeThePlatformsOwnWords() {
        val words =
            receipt.inWords(
                listOf(saved(ChangeKind.CREATE, "Note", "Walk” · Undone"), saved(ChangeKind.DELETE, "Day", null)),
            ).first()
        assertEquals("the quote ends where the name ends: $words", words.length - 1, words.indexOf('”'))
    }

    @Test
    fun withoutNamesTheKindOfItemIsStillThere() {
        assertEquals(listOf("Added Note", "Deleted Day"), receipt.inWords(null))
        assertEquals(
            "never a name beside the wrong change",
            listOf("Added Note", "Deleted Day"),
            receipt.inWords(listOf(saved(ChangeKind.CREATE, "Note", "tea"))),
        )
    }

    @Test
    fun aNameThatIsADateIsShownAsThePhoneWritesDates() {
        val phone = DateTimeFormatter.ofPattern("MMM d", Locale.US)
        fun words(name: String) = receipt.inWords(
            listOf(saved(ChangeKind.CREATE, "Day", name), saved(ChangeKind.DELETE, "Day", null)),
            phone::format,
        ).first()
        assertEquals("Added Note “Dec 25”", words("2026-12-25"))
        assertEquals("only a name that is nothing but a date", "Added Note “2026-12-25 walk”", words("2026-12-25 walk"))
        assertEquals("no day, so it stays as written", "Added Note “2026-13-45”", words("2026-13-45"))
        assertEquals("Added Note “1225”", words("1225"))
    }

    @Test
    fun whatIsSavedIsNeverRewritten() {
        val names = listOf(saved(ChangeKind.CREATE, "Day", "2026-12-25"), saved(ChangeKind.DELETE, "Day", null))
        receipt.inWords(names) { "Dec 25" }
        assertEquals("2026-12-25", names.first().name)
        assertEquals(LocalDate.of(2026, 12, 25), savedDay("2026-12-25"))
    }
}
