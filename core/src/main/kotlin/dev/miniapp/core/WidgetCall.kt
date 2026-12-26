package dev.miniapp.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * One drawing of an app's tile by its widget page. The page reads through [session], which comes from
 * [Gateway.openTile] and so can only read the app's saved items, and says once when it has drawn.
 *
 * Nothing the page says here is trusted: the words for its picture are cut short and made visible, and only the
 * first report counts.
 */
class WidgetCall(val session: AppSession) : MessageHandler {
    private val bridge = ScreenBridge(session)
    private val said = CompletableDeferred<Said>()

    /**
     * What the page said about its drawing.
     *
     * @property label what a screen reader says for the picture. Empty if the page gave none.
     * @property failed true if the page says that it could not draw.
     */
    data class Said(val label: String, val failed: Boolean)

    /** Until the page says that it has drawn. A page that never does keeps this waiting, so the caller sets the limit. */
    suspend fun awaitDrawn(): Said = said.await()

    override suspend fun onMessage(text: String): String? {
        val message = SafeJson.parseObject(text, ScreenBridge.MAX_MESSAGE_CHARS) ?: return bridge.onMessage(text)
        if (message.text("method") != DRAWN) return bridge.answer(message)
        val params = message["params"] as? JsonObject
        val failed = (params?.get("failed") as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
        said.complete(Said(if (failed) "" else label(params?.text("label")), failed))
        // A notification, so it gets no reply, also when it was sent with an id.
        return null
    }

    companion object {
        /** Sent by the page once what it shows is its app's state now. */
        const val DRAWN = "widget/drawn"
        const val LONGEST_LABEL = 200

        /** The first [LONGEST_LABEL] characters, never half of one, with nothing hidden in them. */
        internal fun label(said: String?): String {
            // Trimmed first: made visible, a line break at the end would be a code that is read aloud.
            val cut = said.orEmpty().trim().take(LONGEST_LABEL)
            val whole = if (cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1) else cut
            return visibleText(whole).trim()
        }
    }
}
