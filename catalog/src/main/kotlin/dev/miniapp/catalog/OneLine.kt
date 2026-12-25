package dev.miniapp.catalog

private const val NON_JOINER = 0x200C
private const val JOINER = 0x200D

/**
 * True for text that is one line a person can read: not blank, with no line break, no control character and nothing
 * that hides or turns other text around. The two joiners stay, because scripts such as Persian and Hindi need them.
 *
 * It holds for a text that an app gives to an operation, which is sent to a service, and for every text that a
 * service sends back.
 */
fun isOneLine(text: String): Boolean = text.isNotBlank() && text.codePoints().allMatch { point ->
    when (Character.getType(point).toByte()) {
        Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE, Character.PRIVATE_USE -> false
        Character.FORMAT -> point == NON_JOINER || point == JOINER
        else -> true
    }
}
