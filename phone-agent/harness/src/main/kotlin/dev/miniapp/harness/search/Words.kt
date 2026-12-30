package dev.miniapp.harness.search

import java.text.Normalizer
import java.util.Locale

/**
 * The words that a search compares. This and the rest of the package is `phone-agent/search` written again, and has to
 * give the same ranking. Python counts characters where Kotlin counts UTF-16 units, so lengths are counted in code points.
 */
internal object Words {
    private val small = (
        "a an and are as at be been but by did do does for from had has have i i'm i've im in is it it's " +
            "its just me my of on or our please so some that the their them then there these they this those " +
            "to up us was we were will with you your can could would should oh too also"
        ).split(" ").toSet()

    /**
     * The words that count, in their short form: "Watered the plants" gives water, plant. Small words are left out
     * before accents are taken off, so that the French "thé" (tea) isn't taken for "the".
     */
    fun of(text: String): List<String> = split(lower(text)).filter { it !in small }.map { short(withoutAccents(it)) }

    private fun lower(text: String) =
        Normalizer.normalize(text, Normalizer.Form.NFKC).replace('’', '\'').replace('_', ' ').lowercase(Locale.ROOT)

    private fun withoutAccents(text: String): String {
        val apart = Normalizer.normalize(text, Normalizer.Form.NFKD)
        return buildString {
            for (c in apart.codePoints()) {
                // The Burmese sign is the only part of a letter that has this type and isn't an accent.
                if (Character.getType(c).toByte() != Character.NON_SPACING_MARK || c == 0x102E) appendCodePoint(c)
            }
        }
    }

    /** Runs of letters and digits, with one apostrophe inside. By hand, because Android's patterns take other signs for letters. */
    private fun split(text: String): List<String> {
        val found = mutableListOf<String>()
        var at = 0
        while (at < text.length) {
            val end = run(text, at)
            if (end == at) {
                at += Character.charCount(text.codePointAt(at))
                continue
            }
            val more = if (end < text.length && text[end] == '\'') run(text, end + 1) else end + 1
            val stop = if (more > end + 1) more else end
            found += text.substring(at, stop)
            at = stop
        }
        return found
    }

    /** Where the letters and digits that start at [from] end. */
    private fun run(text: String, from: Int): Int {
        var at = from
        while (at < text.length) {
            val c = text.codePointAt(at)
            if (!isLetterOrNumber(c)) break
            at += Character.charCount(c)
        }
        return at
    }

    private fun isLetterOrNumber(c: Int) = Character.isLetter(c) || when (Character.getType(c).toByte()) {
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }

    /** Takes off the commonest English endings. Other languages keep their words whole. */
    fun short(whole: String): String {
        var word = whole.removeSuffix("'s")
        if (word.size > 4 && word.endsWith("ies")) return word.dropLast(3) + "y"
        val end = listOf("ing", "ed", "es", "s").find { word.endsWith(it) && word.size - it.length >= 3 }
        if (end != null && !word.endsWith("ss")) {
            word = word.dropLast(end.length)
            val last = word.codePointBefore(word.length)
            val twice = word.size > 3 && word.codePointBefore(word.length - Character.charCount(last)) == last
            if (twice && last != 'l'.code && last != 's'.code && last != 'z'.code) word = word.dropLast(
                Character.charCount(last),
            )
        }
        return if (word.size > 3) word.removeSuffix("e") else word
    }

    private val String.size get() = codePointCount(0, length)

    /**
     * How many typing slips turn [a] into [b]: a letter too many, too few, wrong, or two swapped. Gives most + 1 as
     * soon as there are more than [most].
     */
    fun slips(a: IntArray, b: IntArray, most: Int): Int {
        if (kotlin.math.abs(a.size - b.size) > most) return most + 1
        var before = IntArray(0)
        var row = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val new = IntArray(b.size + 1)
            new[0] = i
            for (j in 1..b.size) {
                new[j] = minOf(row[j] + 1, new[j - 1] + 1, row[j - 1] + if (a[i - 1] != b[j - 1]) 1 else 0)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) new[j] = minOf(
                    new[j],
                    before[j - 2] + 1,
                )
            }
            if (new.min() > most) return most + 1
            before = row
            row = new
        }
        return row.last()
    }
}
