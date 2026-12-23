package dev.miniapp.studio

import dev.miniapp.core.visibleText

/**
 * Text from the builder, made safe to show: nothing is hidden, nothing changes the direction of the text around
 * it, and it can't fill the screen without end. Line breaks stay, because a message may need them.
 */
internal fun plain(text: String, max: Int = 4_000): String {
    val lines = text.replace("\r\n", "\n").replace('\t', ' ').split('\n')
    val shown = lines.take(MAX_LINES).joinToString("\n") { visibleText(it.trimEnd()) }.trim()
    val cut = shown.length > max || lines.size > MAX_LINES
    return if (cut) shown.take(max).trimEnd { it.isSurrogate() || it.isWhitespace() } + "…" else shown
}

/** For a name or a label, which has no line breaks. */
internal fun plainLine(text: String, max: Int = 80): String = plain(text.replace(Regex("\\s+"), " "), max)

private const val MAX_LINES = 60
