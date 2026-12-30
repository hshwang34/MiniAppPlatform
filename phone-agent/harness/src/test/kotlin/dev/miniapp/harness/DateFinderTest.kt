package dev.miniapp.harness

import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** The day here is a Wednesday, 12 March 2025, and not the one of the evaluation set. */
class DateFinderTest {
    private fun find(said: String, vararg locales: Locale = arrayOf(Locale.ENGLISH), today: String = "2025-03-12") =
        DateFinder({ LocalDate.parse(today) }, locales.toList()).find(said)

    private fun means(said: String, vararg options: String) = assertEquals(
        said,
        options.toList(),
        find(said).single().options.map { if (it.first == it.last) "${it.first}" else "${it.first}/${it.last}" },
    )

    @Test fun `days around today`() {
        means("today", "2025-03-12")
        means("this evening", "2025-03-12")
        means("Yesterday's run", "2025-03-11")
        means("the day before yesterday", "2025-03-10")
        means("the day after tomorrow", "2025-03-14")
        means("last night", "2025-03-11/2025-03-12")
    }

    @Test fun `a weekday is the last or the next one`() {
        means("on Friday", "2025-03-07", "2025-03-14")
        means("last Friday", "2025-03-07")
        means("next friday", "2025-03-14", "2025-03-21")
        means("on Wednesday", "2025-03-12")
        means("this Sunday", "2025-03-16", "2025-03-09")
    }

    @Test fun `both days of a stretch get the month`() {
        means("from the 3rd to the 5th of May", "2024-05-03/2024-05-05", "2025-05-03/2025-05-05")
        means("10-12 March 2025", "2025-03-10/2025-03-12")
        means("April 28 to 30", "2024-04-28/2024-04-30", "2025-04-28/2025-04-30")
        means("the 30th of the month, no, 30 to 2 May 2025", "2025-04-30/2025-05-02")
        means("May 3 to 5 pm", "2024-05-03", "2025-05-03")
    }

    @Test fun `counting`() {
        means("three weeks ago", "2025-02-19")
        means("in 10 days", "2025-03-22")
        means("a month ago", "2025-02-12")
        means("the last 7 days", "2025-03-05/2025-03-12")
    }

    @Test fun `weeks, months and years`() {
        means("last week", "2025-03-03/2025-03-09")
        means("next month", "2025-04-01/2025-04-30")
        means("this year", "2025-01-01/2025-12-31")
        means("since February", "2025-02-01/2025-02-28", "2026-02-01/2026-02-28")
        means("July 2024", "2024-07-01/2024-07-31")
    }

    @Test fun `days of a month`() {
        means("5 June", "2024-06-05", "2025-06-05")
        means("the 1st of April 2026", "2026-04-01")
        means("April 1st, 2026", "2026-04-01")
        means("on the 31st", "2025-01-31", "2025-03-31")
        means("29 February", "2024-02-29", "2028-02-29")
        means("2025-02-03", "2025-02-03")
    }

    @Test fun `the turn of the year`() {
        assertEquals(
            LocalDate.parse("2026-01-02"),
            find("on Friday", today = "2025-12-31").single().options.last().first,
        )
    }

    @Test fun `ordinary words are no days`() {
        for (said in listOf(
            "It may rain",
            "They march on",
            "The sun is out",
            "31 February",
            "the 3rd bead",
            "I sat down",
            "Sundays",
        ))
            assertEquals(said, emptyList<SaidDate>(), find(said))
    }

    @Test fun `from one day of the month to another`() =
        assertEquals(listOf("from the 4th", "to the 9th"), find("Away from the 4th to the 9th").map { it.words })

    @Test fun `several days keep their order`() =
        assertEquals(listOf("Monday", "tomorrow"), find("Move Monday's walk to tomorrow").map { it.words })

    @Test fun `names of days in the phone's other languages`() {
        val options = find("Am Samstag laufen, 토요일", Locale.ENGLISH, Locale.GERMAN, Locale.KOREAN).map { it.options }
        assertEquals(2, options.size)
        assertEquals(options[0], options[1])
        assertEquals(1, find("el 3 de marzo", Locale.ENGLISH, Locale.forLanguageTag("es")).size)
    }
}
