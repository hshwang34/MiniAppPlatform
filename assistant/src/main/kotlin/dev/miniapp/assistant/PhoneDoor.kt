package dev.miniapp.assistant

import kotlinx.coroutines.flow.Flow

/**
 * The platform, as the panel sees it. It decides everything, and the panel only asks. Both run in the main process,
 * which has no internet. The online one gets no connection to this.
 */
interface PhoneDoor {
    /** Whether the assistant can answer. */
    suspend fun state(): PhoneAnswers

    /** Whether the person lets the assistant use at least one app. */
    suspend fun mayUseAnApp(): Boolean

    /** It forgets what was said before, and gets ready. */
    suspend fun newConversation()

    /** Asks the assistant, and ends after its answer. Cancelling it stops the assistant. */
    fun ask(words: String): Flow<PhoneEvent>

    /** The panel has closed. The assistant stops and forgets. */
    fun endConversation()

    /** For a tap of the person on Undo. It is finished even if the panel goes in the meantime. */
    suspend fun undoShown(requestId: String): UndoAnswer
}

/** What the app has to be, because Android makes the panel and gives it nothing but the app. */
interface HasPhoneDoor {
    val phoneDoor: PhoneDoor
}

/** Whether the assistant can answer. [LOADING] takes seconds, and [READY] can still mean that it has to load. */
enum class PhoneAnswers { READY, LOADING, MISSING, DAMAGED }

enum class PhoneStep {
    LOADING,
    THINKING,

    /** Something was saved or taken back, and there is a notice about it. The answer comes later. */
    CHANGED,

    /** The last one for this request, with the text. */
    ANSWERED,

    /** The last one for a request that was stopped. */
    STOPPED,
}

/**
 * What the assistant tells the panel. What it looked up is never in here, apart from what its answer says.
 *
 * @property text what to show as the answer.
 * @property changed whether this request saved or took back something.
 * @property failed whether it ended without a usable answer.
 */
data class PhoneEvent(
    val step: PhoneStep,
    val text: String? = null,
    val changed: Boolean = false,
    val failed: Boolean = false,
    val notice: DoorNotice? = null,
) {
    val isLast get() = step == PhoneStep.ANSWERED || step == PhoneStep.STOPPED
}

/**
 * What a request has changed so far, or what was undone, in the platform's words. Names of items are in it only if
 * the assistant may read the app.
 *
 * @property title for example "Deleted 3 Days".
 * @property place for example "from Mood Year".
 * @property undoes the request that Undo takes back. Null when there is nothing to undo.
 */
data class DoorNotice(val title: String, val place: String, val deletes: Boolean, val undoes: String? = null)

/**
 * @property notice what was undone, or null if nothing was.
 * @property refused why nothing was undone, in the platform's words.
 */
data class UndoAnswer(val notice: DoorNotice? = null, val refused: String? = null)
