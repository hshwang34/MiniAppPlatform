package dev.miniapp.assistant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

data class Words(val id: String, val mine: Boolean, val text: String)

/** How a request ended is [DONE] only if something was saved or undone, and [FAILED] without an answer. */
enum class Stage { STARTING, READY, LOADING, THINKING, DONE, FAILED, STOPPED }

/** Why there is no conversation. */
enum class Problem { LOCKED, NO_MODEL, NO_APPS, BROKEN }

data class PanelState(
    val stage: Stage = Stage.STARTING,
    val problem: Problem? = null,
    val words: List<Words> = emptyList(),
)

/**
 * One conversation, from opening the panel to closing it. The assistant works in the platform, and only its answers and
 * its notices come here. Nothing is kept afterwards.
 *
 * It must be used from one thread, and [scope] must run on it.
 *
 * @param notices shows the person what was saved. It outlives the conversation.
 * @param onQuiet called after [QUIET_MILLIS] in which nobody said anything.
 */
class Conversation(
    private val scope: CoroutineScope,
    private val door: PhoneDoor,
    private val notices: Notices,
    private val onQuiet: () -> Unit,
) {
    private val _state = MutableStateFlow(PanelState())
    val state: StateFlow<PanelState> = _state.asStateFlow()

    /** Everything that belongs to this conversation. */
    private var talk: Job? = null
    private var quiet: Job? = null

    /** False until the assistant can be asked. */
    private var ready = false

    /** What it does for the last request: [Stage.LOADING] or [Stage.THINKING]. Null when it has ended. */
    private var busy: Stage? = null

    /** Whether the last request saved or undid something. */
    private var changed = false
    private var failed = false
    private var said = 0

    /**
     * The person opened the panel, or asked for it again while it was open. A conversation that is under way goes
     * on, except on a locked phone.
     */
    fun shown(locked: Boolean) {
        val underWay = talk != null && _state.value.problem == null
        if (locked || !underWay) start(locked) else restartQuiet()
    }

    fun start(locked: Boolean) {
        close()
        if (locked) return stop(Problem.LOCKED)
        talk = SupervisorJob(scope.coroutineContext.job)
        inTalk {
            when {
                door.state() !in CAN_ANSWER -> stop(Problem.NO_MODEL)
                !door.mayUseAnApp() -> stop(Problem.NO_APPS)
                else -> {
                    door.newConversation()
                    ready = true
                    showStage()
                    restartQuiet()
                }
            }
        }
    }

    /** Ends everything and forgets what was said. */
    fun close() {
        quiet?.cancel()
        talk?.let {
            it.cancel()
            door.endConversation()
        }
        talk = null
        ready = false
        busy = null
        changed = false
        failed = false
        _state.value = PanelState()
    }

    private fun stop(problem: Problem) {
        quiet?.cancel()
        ready = false
        _state.update { it.copy(problem = problem) }
        showStage()
    }

    private fun inTalk(block: suspend () -> Unit) {
        scope.launch(talk ?: return) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                stop(Problem.BROKEN)
            }
        }
    }

    fun type(text: String) {
        val words = text.trim().take(MAX_TYPED)
        if (!ready || words.isEmpty()) return
        notices.newTask()
        show(words, mine = true)
        // The assistant says so itself only after it has started.
        busy = Stage.THINKING
        changed = false
        failed = false
        showStage()
        restartQuiet()
        inTalk { door.ask(words).collect(::happened) }
    }

    private fun happened(event: PhoneEvent) {
        when (event.step) {
            PhoneStep.LOADING -> busy = Stage.LOADING
            PhoneStep.THINKING -> busy = Stage.THINKING
            PhoneStep.CHANGED -> {
                changed = true
                event.notice?.let(notices::show)
            }
            PhoneStep.ANSWERED -> {
                changed = changed || event.changed
                failed = event.failed
                busy = null
                event.text?.let { show(it, mine = false) }
            }
            PhoneStep.STOPPED -> busy = null
        }
        showStage()
        restartQuiet()
    }

    private fun show(text: String, mine: Boolean) = _state.update {
        it.copy(words = (it.words + Words("${said++}", mine, text)).takeLast(MAX_WORDS))
    }

    private fun showStage() = _state.update {
        it.copy(
            stage = when {
                it.problem != null -> Stage.STOPPED
                !ready -> Stage.STARTING
                else -> busy ?: if (failed) Stage.FAILED else if (changed) Stage.DONE else Stage.READY
            },
        )
    }

    private fun restartQuiet() {
        quiet?.cancel()
        // An answer can take longer than that, and the person may be waiting for it.
        if (!ready || busy != null) return
        quiet = scope.launch {
            delay(QUIET_MILLIS)
            onQuiet()
        }
    }

    companion object {
        const val QUIET_MILLIS = 120_000L
        private const val MAX_TYPED = 2_000
        private const val MAX_WORDS = 50
        private val CAN_ANSWER = setOf(PhoneAnswers.READY, PhoneAnswers.LOADING)
    }
}
