package dev.miniapp.core

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel

/** Messages from one page waiting to be handled, limited in number and in total size. */
class Inbox<S> {
    private val messages = Channel<Pair<String, S>>(MAX_MESSAGES)
    private val waitingChars = AtomicInteger()

    /** Returns false when the page sent too much. The page should then be stopped. */
    fun offer(text: String, sender: S): Boolean {
        if (text.length > ScreenBridge.MAX_MESSAGE_CHARS) return false
        if (waitingChars.addAndGet(text.length) > MAX_WAITING_CHARS) return false
        return messages.trySend(text to sender).isSuccess
    }

    /** Handles messages one at a time and in order, until [close]. */
    suspend fun handleEach(handle: suspend (String, S) -> Unit) {
        for ((text, sender) in messages) {
            handle(text, sender)
            waitingChars.addAndGet(-text.length)
        }
    }

    fun close() {
        messages.cancel()
    }

    companion object {
        internal const val MAX_MESSAGES = 256
        internal const val MAX_WAITING_CHARS = 4 * ScreenBridge.MAX_MESSAGE_CHARS
    }
}
