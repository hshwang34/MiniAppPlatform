package dev.miniapp.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * A button in a widget's picture. Everything about where it is counts in parts of the picture, from 0 to 1.
 *
 * @property name what the app's `press` is called with. Never shown.
 * @property label what a screen reader says for it.
 * @property round how round its corners are: 0 is square, 1 a circle or a pill.
 */
data class WidgetButton(
    val name: String,
    val label: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val round: Float = 0f,
)

/**
 * One piece of a picture that doesn't fill its box: a rectangle with round corners, counted as a [WidgetButton] is. A
 * circle is one as wide as high, with [round] 1.
 */
data class WidgetPiece(val left: Float, val top: Float, val width: Float, val height: Float, val round: Float)

/**
 * What a widget says about its picture. It comes from the app, so [read] cuts everything short, makes hidden
 * characters visible and drops what can't be true.
 *
 * @property label what a screen reader says for the picture. Empty if the page gave none.
 * @property buttons at most [MOST_BUTTONS].
 * @property pieces what is to be seen of the picture. Outside them it is cut away. Empty for one that fills its box.
 */
data class WidgetFacts(
    val label: String = "",
    val buttons: List<WidgetButton> = emptyList(),
    val pieces: List<WidgetPiece> = emptyList(),
) {
    /** For keeping beside the picture. [parse] gives back the same. */
    fun encode(): String = buildJsonObject {
        put("label", label)
        if (buttons.isNotEmpty()) putJsonArray("buttons") {
            for (b in buttons) addJsonObject {
                put("name", b.name)
                put("label", b.label)
                place(b.left, b.top, b.width, b.height, b.round)
            }
        }
        if (pieces.isNotEmpty()) putJsonArray("pieces") {
            for (p in pieces) addJsonObject { place(p.left, p.top, p.width, p.height, p.round) }
        }
    }.toString()

    private fun JsonObjectBuilder.place(left: Float, top: Float, width: Float, height: Float, round: Float) {
        put("left", left)
        put("top", top)
        put("width", width)
        put("height", height)
        put("round", round)
    }

    companion object {
        const val LONGEST_LABEL = 200
        const val MOST_BUTTONS = 4
        const val LONGEST_NAME = 100
        const val LONGEST_BUTTON_LABEL = 60
        const val MOST_PIECES = 32
        /** Less than this part of the picture is neither a button nor a piece. */
        private const val SMALLEST = 0.02f

        /** Null if [text] is not what [encode] made. */
        fun parse(text: String): WidgetFacts? = SafeJson.parseObject(text, ScreenBridge.MAX_MESSAGE_CHARS)?.let(::read)

        fun read(said: JsonObject?): WidgetFacts = WidgetFacts(
            label(said?.text("label"), LONGEST_LABEL),
            (said?.get("buttons") as? JsonArray).orEmpty().take(MOST_BUTTONS).mapNotNull { button(it as? JsonObject) }
                .distinctBy { it.name },
            (said?.get("pieces") as? JsonArray).orEmpty().take(MOST_PIECES).mapNotNull { place(it as? JsonObject) },
        )

        private fun button(said: JsonObject?): WidgetButton? {
            val name = said?.text("name")?.takeIf { it.length in 1..LONGEST_NAME } ?: return null
            val label = label(said.text("label"), LONGEST_BUTTON_LABEL).ifEmpty { return null }
            val place = place(said) ?: return null
            return WidgetButton(name, label, place.left, place.top, place.width, place.height, place.round)
        }

        private fun place(said: JsonObject?): WidgetPiece? {
            val left = said?.part("left") ?: return null
            val top = said.part("top") ?: return null
            // Never past the picture.
            val width = minOf(said.part("width") ?: return null, 1 - left)
            val height = minOf(said.part("height") ?: return null, 1 - top)
            if (width < SMALLEST || height < SMALLEST) return null
            return WidgetPiece(left, top, width, height, said.part("round") ?: 0f)
        }

        private fun JsonObject.part(name: String) = number(this[name] as? JsonPrimitive)?.coerceIn(0f, 1f)
        private fun number(said: JsonPrimitive?) = said?.takeIf { !it.isString }?.floatOrNull?.takeIf { it.isFinite() }

        /** The first [most] characters, never half of one, with nothing hidden in them. */
        internal fun label(said: String?, most: Int): String {
            // Trimmed first: made visible, a line break at the end would be a code that is read aloud.
            val cut = said.orEmpty().trim().take(most)
            val whole = if (cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1) else cut
            return visibleText(whole).trim()
        }
    }
}
