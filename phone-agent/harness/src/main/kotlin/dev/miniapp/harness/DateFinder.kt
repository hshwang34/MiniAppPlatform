package dev.miniapp.harness

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit.DAYS
import java.time.temporal.TemporalAdjusters.next
import java.time.temporal.TemporalAdjusters.nextOrSame
import java.time.temporal.TemporalAdjusters.previous
import java.time.temporal.TemporalAdjusters.previousOrSame
import java.util.Locale

/** A stretch of days. A single day has the same [first] and [last]. */
data class Days(val first: LocalDate, val last: LocalDate = first) {
    operator fun contains(day: LocalDate) = day in first..last
}

/** Words that name a day, and every stretch of days that they can mean. */
data class SaidDate(val words: String, val options: List<Days>, private val today: LocalDate) {
    /** For the model, which then only has to choose and never has to calculate. */
    fun asFact(): String {
        val past = options.singleOrNull { it.last < today }
        val coming = options.singleOrNull { it.first > today }
        // Without these words LFM3 took the first day, whatever the sentence said.
        val means = if (options.size == 2 && past != null && coming != null) {
            // The nearer one first, because a small model tends to take the first.
            val sides = listOf("${past.asText()} if it is over", "${coming.asText()} if it is still to come")
            val pastIsNearer = DAYS.between(past.last, today) <= DAYS.between(today, coming.first)
            (if (pastIsNearer) sides else sides.reversed()).joinToString(", or ")
        } else options.joinToString(" or ") { it.asText() }
        return "\"$words\" is $means."
    }

    private fun Days.asText() = if (first == last) "$first" else "$first to $last"
}

/**
 * Finds the days that a sentence names and works them out, so the model doesn't have to.
 *
 * It says what the words can mean and never guesses: "Sunday" is the last one or the next one. Names of weekdays and
 * months come from the system's language data for [locales]. The other words are English so far. Words that it doesn't
 * know, such as "at Easter", are simply not found.
 */
class DateFinder(private val today: () -> LocalDate, locales: List<Locale> = listOf(Locale.ENGLISH)) {
    private val weekdays = names(locales, DayOfWeek.entries) { style, locale -> getDisplayName(style, locale) }
    private val months = names(locales, Month.entries) { style, locale -> getDisplayName(style, locale) }

    private val weekday = weekdays.pattern()
    private val month = months.pattern()

    private class Rule(
        pattern: String,
        val ignoreCase: Boolean = true,
        val meaning: (MatchResult, LocalDate) -> List<Days>?,
    ) {
        val regex = Regex(
            "(?<![\\p{L}\\d])(?:$pattern)(?![\\p{L}\\d])",
            if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet(),
        )
    }

    // The first rule that fits a place in the sentence wins, so longer phrases come first.
    private val rules = listOf(
        Rule("""(\d{4})-(\d\d)-(\d\d)""") { m, _ -> day(m.int(1), m.int(2), m.int(3))?.let { listOf(Days(it)) } },
        Rule("day before yesterday") { _, now -> listOf(Days(now.minusDays(2))) },
        Rule("day after tomorrow") { _, now -> listOf(Days(now.plusDays(2))) },
        Rule("yesterday") { _, now -> listOf(Days(now.minusDays(1))) },
        // One night belongs to two days.
        Rule("last night") { _, now -> listOf(Days(now.minusDays(1), now)) },
        Rule("tomorrow") { _, now -> listOf(Days(now.plusDays(1))) },
        Rule("today|tonight|this (?:morning|afternoon|evening)") { _, now -> listOf(Days(now)) },
        Rule("""($COUNT) (day|week|month|year)s? ago""") { m, now -> now.shifted(m, -1) },
        Rule("""in ($COUNT) (day|week|month|year)s?(?: time)?""") { m, now -> now.shifted(m, 1) },
        Rule("""(last|past|next) ($COUNT) (day|week|month|year)s""") { m, now ->
            val back = m.groupValues[1].lowercase() != "next"
            now.shifted(m, if (back) -1 else 1, group = 2)
                ?.map { if (back) Days(it.first, now) else Days(now, it.first) }
        },
        Rule("(last|this|next) (week|month|year)") { m, now -> listOf(calendar(m, now)) },
        // The month belongs to both days, and both to one year.
        Rule(
            """(\d{1,2})(?:st|nd|rd|th)? ?(?:to|until|till|through|and|-|–) ?(?:the )?(\d{1,2})(?:st|nd|rd|th)?(?: of)? ($month)(?:,? (\d{4}))?""",
        ) { m, now ->
            fromTo(m.int(1), dayOfMonth(m, 2, 3, 4, now))
        },
        Rule(
            """($month) (?:the )?(\d{1,2})(?:st|nd|rd|th)? ?(?:to|until|till|through|-|–) ?(?:the )?(\d{1,2})(?:st|nd|rd|th)?(?! ?[ap]\.?m)(?!:\d)(?:,? (\d{4}))?""",
        ) { m, now ->
            fromTo(m.int(2), dayOfMonth(m, 3, 1, 4, now))
        },
        Rule("""(\d{1,2})(?:st|nd|rd|th|\.)?(?: of| de)? ($month),?(?: (\d{4}))?""") { m, now ->
            dayOfMonth(m, 1, 2, 3, now)
        },
        Rule("""($month) (?:the )?(\d{1,2})(?:st|nd|rd|th)?(?:,? (\d{4}))?""") { m, now ->
            dayOfMonth(m, 2, 1, 3, now)
        },
        Rule("""(last|this|next)? ?($weekday)""") { m, now ->
            val name = weekdays.getValue(m.groupValues[2].lowercase())
            when (m.groupValues[1].lowercase()) {
                "last" -> listOf(Days(now.with(previous(name))))
                // People mean the coming one or the one in the week after.
                "next" -> now.with(next(name)).let { listOf(Days(it), Days(it.plusWeeks(1))) }
                "this" -> listOf(Days(now.with(nextOrSame(name))), Days(now.with(previousOrSame(name))))
                else -> listOf(Days(now.with(previousOrSame(name))), Days(now.with(nextOrSame(name))))
            }.distinct()
        },
        Rule("""($month) (\d{4})""") { m, _ -> listOf(month(m.int(2), months.getValue(m.groupValues[1].lowercase()))) },
        // "May" and "march" are also ordinary words, so a month alone needs a word in front that goes with a time.
        Rule("""(?:in|since|until|till|by|from|for|during|last|next|this) ($month)""") { m, now ->
            val wanted = months.getValue(m.groupValues[1].lowercase())
            val years = listOf(now.year - 1, now.year, now.year + 1).map { month(it, wanted) }
            listOfNotNull(years.lastOrNull { it.first <= now }, years.firstOrNull { it.last >= now }).distinct()
        },
        Rule("""(?:on|by|to|until|till|since|from|before|after) the (\d{1,2})(?:st|nd|rd|th)""") { m, now ->
            val around = (-2L..2L).mapNotNull { YearMonth.from(now).plusMonths(it).dayOrNull(m.int(1)) }
            listOfNotNull(around.lastOrNull { it <= now }, around.firstOrNull { it >= now }).distinct().map { Days(it) }
        },
    )

    /** The days in everything that was said, by the person or the assistant. */
    fun find(talk: List<Turn>): List<SaidDate> = talk.flatMap {
        when (it) {
            is Turn.Person -> find(it.said)
            is Turn.Assistant -> find(it.said.unquoted())
            is Turn.Used -> emptyList()
        }
    }.distinct()

    fun day(): LocalDate = today()

    fun find(said: String): List<SaidDate> {
        val now = today()
        val found = mutableListOf<Pair<IntRange, SaidDate>>()
        for (rule in rules) for (match in rule.regex.findAll(said)) {
            if (found.any { (place, _) -> place.first <= match.range.last && match.range.first <= place.last }) continue
            val options = rule.meaning(match, now)?.takeIf { it.isNotEmpty() } ?: continue
            found += match.range to SaidDate(match.value.trim(), options, now)
        }
        return found.sortedBy { it.first.first }.map { it.second }.distinct()
    }

    private fun fromTo(first: Int, lasts: List<Days>?) = lasts?.mapNotNull { (last) ->
        val month = YearMonth.from(last).let { if (first > last.dayOfMonth) it.minusMonths(1) else it }
        month.dayOrNull(first)?.let { Days(it, last) }
    }

    private fun dayOfMonth(m: MatchResult, dayAt: Int, monthAt: Int, yearAt: Int, now: LocalDate): List<Days>? {
        val name = months.getValue(m.groupValues[monthAt].lowercase()).value
        m.groupValues[yearAt].toIntOrNull()?.let { year ->
            return day(year, name, m.int(dayAt))?.let { listOf(Days(it)) }
        }
        // Four years on each side, because of 29 February.
        val years = (now.year - 4..now.year + 4).mapNotNull { day(it, name, m.int(dayAt)) }
        return listOfNotNull(years.lastOrNull { it <= now }, years.firstOrNull { it >= now }).distinct().map {
            Days(it)
        }
    }

    private companion object {
        val NUMBERS =
            listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
        val COUNT = """\d{1,4}|an?|a couple of|${NUMBERS.joinToString("|")}"""

        fun MatchResult.int(group: Int) = groupValues[group].toInt()

        fun day(year: Int, month: Int, day: Int): LocalDate? = try {
            LocalDate.of(year, month, day)
        } catch (_: java.time.DateTimeException) {
            null
        }

        fun YearMonth.dayOrNull(day: Int) = if (isValidDay(day)) atDay(day) else null

        fun month(year: Int, month: Month) = YearMonth.of(year, month).let { Days(it.atDay(1), it.atEndOfMonth()) }

        fun LocalDate.shifted(m: MatchResult, direction: Int, group: Int = 1): List<Days>? {
            val word = m.groupValues[group].lowercase()
            val count = direction * when {
                word == "a" || word == "an" -> 1L
                word == "a couple of" -> 2L
                else -> word.toLongOrNull() ?: (NUMBERS.indexOf(word) + 1L)
            }
            val day = when (m.groupValues[group + 1].lowercase()) {
                "day" -> plusDays(count)
                "week" -> plusWeeks(count)
                "month" -> plusMonths(count)
                else -> plusYears(count)
            }
            return listOf(Days(day))
        }

        fun calendar(m: MatchResult, now: LocalDate): Days {
            val step = when (m.groupValues[1].lowercase()) {
                "last" -> -1L;
                "next" -> 1L;
                else -> 0L
            }
            return when (m.groupValues[2].lowercase()) {
                "week" -> now.with(previousOrSame(DayOfWeek.MONDAY)).plusWeeks(step).let { Days(it, it.plusDays(6)) }
                "month" -> now.plusMonths(step).let { month(it.year, it.month) }
                else -> now.plusYears(step).year.let { Days(LocalDate.of(it, 1, 1), LocalDate.of(it, 12, 31)) }
            }
        }

        /** Full names, and short ones of three letters or more, because "Mo" or "S" are too short to be sure. */
        fun <T> names(locales: List<Locale>, all: List<T>, name: T.(TextStyle, Locale) -> String): Map<String, T> =
            locales.flatMap { locale ->
                all.flatMap { one ->
                    val full =
                        listOf(TextStyle.FULL, TextStyle.FULL_STANDALONE).map { one.name(it, locale).lowercase(locale) }
                    // "Sun", "sat" and "mar" are ordinary words as well, so only full names count.
                    full.filter { it.length > 1 }.map { it to one }
                }
            }.toMap()

        fun Map<String, *>.pattern() = keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
    }
}
