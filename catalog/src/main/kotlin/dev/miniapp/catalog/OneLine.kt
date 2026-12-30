package dev.miniapp.catalog

private const val NON_JOINER = 0x200C
private const val JOINER = 0x200D

/**
 * True for text that is one line a person can read: not blank, with no line break, no control character and nothing
 * that is hidden or turns other text around ([isHidden]). The two joiners stay, because scripts such as Persian and
 * Hindi need them.
 *
 * It holds for a text that an app gives to an operation, which is sent to a service, and for every text that a
 * service sends back.
 */
fun isOneLine(text: String): Boolean = text.isNotBlank() &&
    text.codePoints().allMatch { !isHidden(it) || it == NON_JOINER || it == JOINER } &&
    // A name of joiners alone has nothing to read either.
    text.codePoints().anyMatch { !isHidden(it) && !Character.isWhitespace(it) && !Character.isSpaceChar(it) }

/**
 * Characters with no shape of their own: controls, formatting, line breaks and Unicode's "default ignorable". The one
 * definition for the whole platform: what a one-line text may not hold is what a visible text writes as a code.
 */
fun isHidden(c: Int): Boolean = when (Character.getType(c).toByte()) {
    Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
    Character.SURROGATE, Character.PRIVATE_USE,
    -> true
    // New emoji may be unknown to an older phone.
    Character.UNASSIGNED -> !isEmoji(c)
    else ->
        c == 0x034F || c in 0x115F..0x1160 || c in 0x17B4..0x17B5 || c in 0x180B..0x180F || c == 0x2800 ||
            c == 0x3164 || c in 0xFE00..0xFE0F || c == 0xFFA0 || c in 0xE0000..0xE0FFF
}

/** The ranges that hold emoji, also those that are not given out yet. */
fun isEmoji(c: Int): Boolean = c in 0x1F000..0x1FAFF || c in 0x2600..0x27BF || c in 0x2190..0x23FF ||
    c in 0x25A0..0x25FF || c in 0x2900..0x297F || c in 0x2B00..0x2BFF ||
    c in intArrayOf(0xA9, 0xAE, 0x203C, 0x2049, 0x2122, 0x2139, 0x3030, 0x303D, 0x3297, 0x3299)
