package dev.miniapp.assistant

import dev.miniapp.assistant.door.DoorNotice
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the undo notice shows.
 *
 * @property undoes the request that its button undoes, or null for no Undo button.
 * @property stays until the person does something about it.
 */
data class Notice(
    val title: String,
    val place: String,
    val kind: Kind,
    val undoes: String? = null,
    val stays: Boolean = false,
) {
    enum class Kind { SAVED, UNDONE, NOT_UNDONE }
}

/** How long a notice is up. The designer's proposal, not yet tried by people. */
object NoticeTimes {
    const val SAVED_MILLIS = 10_000L
    const val UNDONE_MILLIS = 4_000L
}

/**
 * The one notice about what the assistant saved last, with Undo. A newer one takes its place, and it can stay
 * after the conversation has ended. Its words come from the platform.
 *
 * It must be used from one thread, and [scope] must run on it.
 *
 * @param atLeast makes a time longer for people who asked Android for more, or null for no limit.
 */
class Notices(
    private val scope: CoroutineScope,
    private val openDoor: () -> PhoneDoor,
    private val atLeast: (millis: Long) -> Long?,
) {
    private val _shown = MutableStateFlow<Notice?>(null)
    val shown: StateFlow<Notice?> = _shown.asStateFlow()

    /** Whether an undo is waiting for the platform. The window must stay for that, because it may be refused. */
    private val _undoing = MutableStateFlow(false)
    val undoing: StateFlow<Boolean> = _undoing.asStateFlow()

    /** A refused undo that something newer covers. The person must learn of it, so it comes after that. */
    private var refused: Notice? = null
    private var going: Job? = null
    private var held = false

    fun show(notice: DoorNotice) = show(
        Notice(
            notice.title, notice.place, if (notice.undoes != null) Notice.Kind.SAVED else Notice.Kind.UNDONE,
            notice.undoes, stays = notice.deletes,
        ),
    )

    private fun show(notice: Notice) {
        held = false
        _shown.value?.takeIf { it.kind == Notice.Kind.NOT_UNDONE }?.let { refused = it }
        _shown.value = notice
        startClock()
    }

    /** The person asked for something else. The earlier task is still in the history. */
    fun newTask() = dismiss()

    fun dismiss() {
        going?.cancel()
        val next = refused
        refused = null
        _shown.value = null
        if (next != null) show(next)
    }

    /** Nothing can be shown any more. */
    fun clear() {
        refused = null
        dismiss()
    }

    /** The clock stops while a finger is on the notice, and starts again after that. */
    fun hold(yes: Boolean) {
        if (held == yes) return
        held = yes
        if (yes) going?.cancel() else startClock()
    }

    private fun startClock() {
        going?.cancel()
        val notice = _shown.value ?: return
        // It must not go away while the platform works on it.
        if (notice.stays || _undoing.value) return
        val time = atLeast(if (notice.kind == Notice.Kind.UNDONE) NoticeTimes.UNDONE_MILLIS else NoticeTimes.SAVED_MILLIS)
            ?: return
        going = scope.launch {
            delay(time)
            dismiss()
        }
    }

    fun undo() {
        val request = _shown.value?.undoes ?: return
        if (_undoing.value) return
        _undoing.value = true
        going?.cancel()
        scope.launch {
            val result = undo(request)
            val notice = result.notice
            val failure = Notice("Couldn't undo", result.message ?: UNKNOWN, Notice.Kind.NOT_UNDONE)
                .takeUnless { result.status == DoorStatus.DONE && notice != null }
            val shown = _shown.value
            // The person may have asked for something else, or something newer may be on it by now.
            val covered = shown != null && shown.undoes != request
            if (covered) refused = failure ?: refused
            _undoing.value = false
            when {
                covered -> startClock()
                failure != null -> show(failure)
                shown != null -> show(notice!!)
            }
        }
    }

    private suspend fun undo(request: String): DoorResult {
        // The conversation, and its door, may be closed already.
        val door = openDoor()
        return try {
            door.undoShown(request)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            DoorResult(DoorStatus.REFUSED, message = UNKNOWN)
        } finally {
            door.close()
        }
    }

    private companion object {
        const val UNKNOWN = "MiniApps didn't answer. Activity shows whether it was undone."
    }
}
