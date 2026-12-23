package dev.miniapp.core

import java.lang.Character.UnicodeScript
import java.text.Normalizer

/**
 * Makes text safe to show where the person decides something. Characters that are invisible, that move
 * other text or that start a new line are written as a code, such as `⟦U+200B⟧`.
 *
 * Joiners stay as they are where emoji and scripts such as Persian and Hindi need them. That leaves a few
 * invisible characters unmarked, so [visiblePair] marks those too when nothing else differs.
 */
fun visibleText(text: String): String = escape(text, strict = false)

/** Shows two values, making sure a difference in hidden characters can be seen. */
internal fun visiblePair(before: String, after: String): Pair<String, String> {
    val strict = before != after && looks(before) == looks(after)
    return escape(before, strict) to escape(after, strict)
}

/** The first part of safe text, without cutting through a character or a code such as `⟦U+200B⟧`. */
internal fun String.start(max: Int): String {
    if (length <= max) return this
    val end = if (this[max - 1].isHighSurrogate()) max - 1 else max
    val code = lastIndexOf('⟦', end - 1)
    return substring(0, if (code >= 0 && indexOf('⟧', code) >= end) code else end)
}

/** What is left when hidden differences are ignored. */
internal fun looks(text: String): String = buildString {
    for (c in Normalizer.normalize(text, Normalizer.Form.NFKC).codePoints()) {
        if (isSpace(c)) append(' ') else if (!isHidden(c)) appendCodePoint(c)
    }
}

/** True when a person could take two of these for the same. */
internal fun looksTwice(labels: Collection<String>): Boolean =
    labels.distinctBy { looks(it).lowercase().trim().replace(spaces, " ") }.size != labels.size

private val spaces = Regex(" +")

private const val JOINER = 0x200D
private const val NON_JOINER = 0x200C
private const val EMOJI_STYLE = 0xFE0F
private const val KEYCAP = 0x20E3
private val hashAndStar = setOf('#'.code, '*'.code)
private const val MAX_MARKS = 4

private fun escape(text: String, strict: Boolean): String {
    val points = text.codePoints().toArray()
    val out = StringBuilder(text.length)
    var marks = 0
    var i = 0
    while (i < points.size) {
        val c = points[i]
        val flag = if (strict) 0 else flagTagsAt(points, i)
        if (flag > 0) {
            repeat(flag) { out.appendCodePoint(points[i + it]) }
            i += flag
            continue
        }
        marks = if (isMark(c)) marks + 1 else 0
        val code = when {
            c == '⟦'.code -> true // Otherwise text could imitate a code.
            isHidden(c) -> strict || !isNeeded(points, i)
            // A pile of marks can cover the text around it.
            isMark(c) -> strict || marks > MAX_MARKS
            isSpace(c) -> strict && c != ' '.code
            else -> false
        }
        if (code) out.append("⟦U+%04X⟧".format(c)) else out.appendCodePoint(c)
        i++
    }
    return out.toString()
}

/** True for a hidden character that emoji or a script needs in this place. */
private fun isNeeded(points: IntArray, i: Int): Boolean {
    val before = points.getOrNull(i - 1) ?: return false
    val after = points.getOrNull(i + 1)
    return when (points[i]) {
        EMOJI_STYLE -> isEmoji(before) || (after == KEYCAP && (before in '0'.code..'9'.code || before in hashAndStar))
        JOINER -> after != null &&
            ((isEmoji(before) || before == EMOJI_STYLE) && isEmoji(after) || joinsLetters(before, after))
        NON_JOINER -> after != null && joinsLetters(before, after)
        else -> false
    }
}

private fun joinsLetters(before: Int, after: Int) =
    UnicodeScript.of(after) in joiningScripts &&
        (UnicodeScript.of(before) in joiningScripts || isMark(before) && !isHidden(before))

private val joiningScripts = setOf(
    UnicodeScript.ARABIC, UnicodeScript.SYRIAC, UnicodeScript.NKO, UnicodeScript.DEVANAGARI,
    UnicodeScript.BENGALI, UnicodeScript.GURMUKHI, UnicodeScript.GUJARATI, UnicodeScript.ORIYA,
    UnicodeScript.TAMIL, UnicodeScript.TELUGU, UnicodeScript.KANNADA, UnicodeScript.MALAYALAM,
    UnicodeScript.SINHALA, UnicodeScript.KHMER, UnicodeScript.MYANMAR,
)

/** The flags of England, Scotland and Wales are a black flag followed by hidden letters. */
private fun flagTagsAt(points: IntArray, i: Int): Int {
    if (points[i] != 0x1F3F4) return 0
    return flagTags.find { tags -> tags.indices.all { points.getOrNull(i + 1 + it) == tags[it] } }
        ?.let { it.size + 1 } ?: 0
}

private val flagTags = listOf("gbeng", "gbsct", "gbwls").map { name -> name.map { 0xE0000 + it.code } + 0xE007F }

private fun isEmoji(c: Int) = c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2190..0x23FF ||
    c in 0x25A0..0x25FF || c in 0x2900..0x297F || c in 0x2B00..0x2BFF ||
    c in intArrayOf(0xA9, 0xAE, 0x203C, 0x2049, 0x2122, 0x2139, 0x3030, 0x303D, 0x3297, 0x3299)

private fun isMark(c: Int) = when (Character.getType(c).toByte()) {
    Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
    else -> false
}

private fun isSpace(c: Int) = Character.getType(c).toByte() == Character.SPACE_SEPARATOR

/** Characters with no shape of their own: controls, formatting, line breaks and Unicode's "default ignorable". */
internal fun isHidden(c: Int): Boolean = when (Character.getType(c).toByte()) {
    Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
    Character.SURROGATE, Character.PRIVATE_USE,
    -> true
    // New emoji may be unknown to an older phone.
    Character.UNASSIGNED -> !isEmoji(c)
    else -> c == 0x034F || c in 0x115F..0x1160 || c in 0x17B4..0x17B5 || c in 0x180B..0x180F || c == 0x2800 ||
        c == 0x3164 || c in 0xFE00..0xFE0F || c == 0xFFA0 || c in 0xE0000..0xE0FFF
}
