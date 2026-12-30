package dev.miniapp.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** What came of a press of a button on a widget. */
enum class Pressed {
    SAVED,
    /** The app's code ran and changed nothing. */
    NOTHING,
    /** Nothing was saved: the app's code failed, or the platform refused the change. */
    FAILED,
}

/**
 * One drawing of an app's tile by its widget page. The page reads through [session], which comes from
 * [Gateway.openTile] and so can only read the app's saved items, and says once when it has drawn.
 *
 * If the person pressed a button on it, [session] comes from [Gateway.openPress] and [save] is there. The page then
 * runs the app's code for that button, says once that this is done, and draws what is saved after it.
 *
 * Nothing the page says here is trusted: see [WidgetFacts]. Only the first report counts.
 *
 * @param save saves what the press collected, and says whether that was anything. Null while there is no press.
 */
class WidgetCall(val session: AppSession, private val save: (suspend () -> Boolean)? = null) : MessageHandler {
    private val bridge = ScreenBridge(session)
    private val said = CompletableDeferred<Said>()
    private val press = CompletableDeferred<Pressed>()

    /**
     * What the page said about its drawing.
     *
     * @property failed true if the page says that it could not draw.
     */
    data class Said(val facts: WidgetFacts, val failed: Boolean) {
        val label get() = facts.label
    }

    /** Until the page says that it has drawn. A page that never does keeps this waiting, so the caller sets the limit. */
    suspend fun awaitDrawn(): Said = said.await()

    /** Done as soon as the press is saved, or can't be. Never done without a press. */
    val pressed: Deferred<Pressed> get() = press

    override suspend fun onMessage(text: String): String? {
        val message = SafeJson.parseObject(text, ScreenBridge.MAX_MESSAGE_CHARS) ?: return bridge.onMessage(text)
        val params = message["params"] as? JsonObject
        return when (message.text("method")) {
            DRAWN -> {
                val failed = params.saysFailed()
                said.complete(Said(if (failed) WidgetFacts() else WidgetFacts.read(params), failed))
                // A notification, so it gets no reply, also when it was sent with an id.
                null
            }
            PRESSED -> bridge.reply(message) {
                if (save == null || press.isCompleted) refuse(RefusalCode.TOOL_READ_ONLY, "There is no press to save.")
                if (params.saysFailed()) press.complete(Pressed.FAILED)
                else try {
                    press.complete(if (save.invoke()) Pressed.SAVED else Pressed.NOTHING)
                } finally {
                    // Whatever went wrong: a transaction saves all of it or nothing.
                    press.complete(Pressed.FAILED)
                }
                JsonObject(emptyMap())
            }
            else -> bridge.answer(message)
        }
    }

    private fun JsonObject?.saysFailed() =
        (this?.get("failed") as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true

    companion object {
        /** Sent by the page once what it shows is its app's state now. */
        const val DRAWN = "widget/drawn"
        /** Sent by the page once the app's code for the pressed button has run. */
        const val PRESSED = "widget/pressed"
    }
}
