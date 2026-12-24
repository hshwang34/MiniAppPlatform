package dev.miniapp.assistant

import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class Words(val id: String, val mine: Boolean, val text: String, val settled: Boolean)

/** How a typed request ended is [DONE] only if something was saved or undone, and [FAILED] without an answer. */
enum class Stage { CONNECTING, LOADING, LISTENING, THINKING, SPEAKING, DONE, FAILED, STOPPED }

/** Why there is no conversation. Each has one thing to do about it. */
enum class Problem { LOCKED, NOT_SET_UP, NO_MODEL, PLATFORM_MISSING, OTHER_PLATFORM, OUTDATED, NO_APPS, NO_CONNECTION, CONNECTION_LOST }

data class PanelState(
    val stage: Stage = Stage.CONNECTING,
    val problem: Problem? = null,
    val words: List<Words> = emptyList(),
    val microphone: Boolean = false,
    /** Whether the agent can hear. Talking is only offered then. */
    val hears: Boolean = false,
    /** Null until that is known. */
    val who: WhoAnswers? = null,
)

/**
 * What has to be known before a conversation can start.
 *
 * @property microphone whether it may be used.
 * @property setUp whether there is a computer to connect to.
 * @property hears whether the agent on the computer could hear the last time.
 * @property chosen who answers, or null if the person never chose.
 */
data class Start(
    val microphone: Boolean, val locked: Boolean, val setUp: Boolean, val hears: Boolean = false,
    val chosen: WhoAnswers? = null,
)

/**
 * One conversation, from opening the panel to closing it. With an agent on a computer, it passes the agent's questions
 * to the platform and the platform's answers back. The assistant on this phone needs no such help. Nothing is kept
 * afterwards.
 *
 * It must be used from one thread, and [scope] must run on it.
 *
 * @param notices shows the person what was saved. It outlives the conversation.
 * @param onQuiet called after [QUIET_MILLIS] in which nobody said anything.
 */
class Conversation(
    private val scope: CoroutineScope,
    private val openDoor: () -> PhoneDoor,
    private val lines: VoiceLines,
    private val askForPass: suspend () -> Pass,
    private val notices: Notices,
    private val onQuiet: () -> Unit,
    private val today: () -> LocalDate = LocalDate::now,
    private val phoneLine: (PhoneDoor) -> VoiceLine = ::PhoneLine,
) {
    private val _state = MutableStateFlow(PanelState())
    val state: StateFlow<PanelState> = _state.asStateFlow()

    private var door: PhoneDoor? = null
    private var line: VoiceLine? = null
    /** Everything that belongs to this conversation. */
    private var talk: Job? = null
    private var quiet: Job? = null

    /** Null until the agent is there, and while the connection is interrupted. */
    private var agent: AgentState? = null

    private var beforeInterruption: AgentState? = null
    /** Whether the last request saved or undid something. */
    private var changed = false
    private var failed = false
    private var typed = 0

    /**
     * The person opened the panel, or asked for it again while it was open. A conversation that is under way goes
     * on, except on a locked phone.
     */
    fun shown(with: Start) {
        val underWay = talk != null && _state.value.problem == null
        if (with.locked || !underWay) start(with) else restartQuiet()
    }

    fun start(with: Start) {
        close()
        _state.value =
            PanelState(microphone = with.microphone, hears = with.hears && with.chosen != WhoAnswers.PHONE, who = with.chosen)
        when {
            with.locked -> return stop(Problem.LOCKED)
            with.chosen == WhoAnswers.COMPUTER && !with.setUp -> return stop(Problem.NOT_SET_UP)
        }
        val talk = SupervisorJob(scope.coroutineContext.job).also { talk = it }
        scope.launch(talk) {
            try {
                connect(talk, with)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DoorClosed) {
                stop(
                    when (e.why) {
                        DoorClosed.Why.OUTDATED -> Problem.OUTDATED
                        DoorClosed.Why.OTHER_SIGNER -> Problem.OTHER_PLATFORM
                        else -> Problem.PLATFORM_MISSING
                    },
                )
            } catch (_: Exception) {
                stop(Problem.NO_CONNECTION)
            }
        }
    }

    private suspend fun connect(talk: Job, with: Start) {
        val door = openDoor().also { door = it }
        // Only asked if it matters, so that nothing here depends on the phone's model when the computer answers.
        val phone = if (with.chosen == WhoAnswers.COMPUTER) null else door.phoneState()
        val onPhone = phone != null && WhoAnswers.of(with.chosen, phone) == WhoAnswers.PHONE
        _state.update {
            it.copy(who = if (onPhone) WhoAnswers.PHONE else WhoAnswers.COMPUTER, hears = it.hears && !onPhone)
        }
        if (onPhone && !phone.canAnswer) return stop(Problem.NO_MODEL)
        if (!onPhone && !with.setUp) return stop(Problem.NOT_SET_UP)
        if (door.apps().apps.isEmpty()) return stop(Problem.NO_APPS)
        val line = (if (onPhone) phoneLine(door) else lines.create(::answer)).also { line = it }
        // Before opening, so that nothing said in between is lost.
        scope.launch(talk, CoroutineStart.UNDISPATCHED) { line.events.collect(::happened) }
        try {
            withTimeout(CONNECT_MILLIS) {
                val pass = if (onPhone) Pass.NONE else askForPass()
                _state.update { it.copy(hears = pass.hears) }
                line.open(pass, with.microphone && pass.hears)
            }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("The agent did not come.", e)
        }
        if (agent == null) agent = AgentState.LISTENING
        showStage()
        restartQuiet()
    }

    /** Ends everything and forgets what was said. */
    fun close() {
        quiet?.cancel()
        talk?.cancel()
        talk = null
        line?.close()
        line = null
        door?.close()
        door = null
        agent = null
        changed = false
        failed = false
        _state.value = PanelState()
    }

    private fun stop(problem: Problem) {
        quiet?.cancel()
        line?.close()
        line = null
        _state.update { it.copy(problem = problem) }
        showStage()
    }

    fun type(text: String) {
        val said = text.trim().take(MAX_TYPED)
        val line = line ?: return
        if (said.isEmpty()) return
        notices.newTask()
        show(Words("typed-${typed++}", mine = true, said, settled = true))
        // The agent says so itself only after it has read the tools.
        agent = AgentState.THINKING
        changed = false
        failed = false
        showStage()
        restartQuiet()
        talk?.let {
            scope.launch(it) {
                try {
                    line.type(said)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    stop(Problem.CONNECTION_LOST)
                }
            }
        }
    }

    private fun happened(event: LineEvent) {
        when (event) {
            is LineEvent.Agent -> {
                agent = event.state
                showStage()
            }
            is LineEvent.Failed -> {
                failed = event.yes
                showStage()
            }
            is LineEvent.Said -> {
                if (event.mine && _state.value.words.none { it.id == event.id }) notices.newTask()
                show(Words(event.id, event.mine, event.text, event.settled))
            }
            is LineEvent.Changed -> {
                changed = true
                event.notice?.let(notices::show)
            }
            LineEvent.Interrupted -> {
                beforeInterruption = agent
                agent = null
                showStage()
            }
            LineEvent.Restored -> {
                agent = agent ?: beforeInterruption
                showStage()
            }
            LineEvent.Lost -> stop(Problem.CONNECTION_LOST)
        }
        restartQuiet()
    }

    private fun show(words: Words) = _state.update { state ->
        val at = state.words.indexOfFirst { it.id == words.id }
        val all = if (at < 0) state.words + words else state.words.toMutableList().also { it[at] = words }
        state.copy(words = all.takeLast(MAX_WORDS))
    }

    private fun showStage() = _state.update {
        it.copy(
            stage = when {
                it.problem != null -> Stage.STOPPED
                agent == AgentState.LISTENING && failed -> Stage.FAILED
                agent == AgentState.LISTENING && changed && !it.hears -> Stage.DONE
                else -> agent?.let { doing -> Stage.valueOf(doing.name) } ?: Stage.CONNECTING
            },
        )
    }

    private fun restartQuiet() {
        quiet?.cancel()
        // The model on this phone can take longer than that to answer, and the person may be waiting for it.
        val working = agent == AgentState.LOADING || agent == AgentState.THINKING
        if (_state.value.problem != null || working && _state.value.who == WhoAnswers.PHONE) return
        quiet = scope.launch {
            delay(QUIET_MILLIS)
            onQuiet()
        }
    }

    // What the agent asks

    private suspend fun answer(method: String, payload: String): String {
        val door = door ?: throw IllegalStateException("The panel is closed.")
        val input = json.parseToJsonElement(payload).jsonObject
        fun text(name: String) = input.getValue(name).jsonPrimitive.content
        return when (method) {
            LIST_APPS -> buildJsonObject {
                // The person's own date. The computer can be in another time zone.
                put("today", today().toString())
                put("apps", buildJsonArray {
                    for (app in door.apps().apps) add(buildJsonObject { put("appId", app.appId); put("name", app.name) })
                })
            }.toString()
            LIST_TOOLS -> buildJsonObject { put("tools", door.tools(text("appId")).tools) }.toString()
            CALL_TOOL -> answer {
                door.call(text("requestId"), text("appId"), text("tool"), input.getValue("arguments").jsonObject.toString())
            }
            UNDO_LAST -> answer { door.undoLast(text("requestId")) }
            else -> throw IllegalArgumentException("Unknown request.")
        }
    }

    private suspend fun answer(ask: suspend () -> DoorResult): String {
        val result = try {
            ask()
        } catch (_: DoorClosed) {
            // It may have been saved just before. Saying "nothing was saved" could be wrong, and so could trying again.
            DoorResult(
                DoorStatus.REFUSED, code = "STOPPED",
                message = "MiniApps stopped before it answered. If this was a change, it may or may not be saved. " +
                    "Activity in MiniApps shows it.",
            )
        }
        if (result.status == DoorStatus.DONE && !result.changed.isNullOrEmpty()) changed = true
        result.notice?.let(notices::show)
        return json.encodeToString(DoorResult.serializer(), result.copy(notice = null))
    }

    companion object {
        const val QUIET_MILLIS = 120_000L
        const val CONNECT_MILLIS = 15_000L
        private const val MAX_TYPED = 2_000
        private const val MAX_WORDS = 50

        // The same names as in voice-agent/src/voice_agent/phone.py.
        const val LIST_APPS = "miniapps.list"
        const val LIST_TOOLS = "miniapps.tools"
        const val CALL_TOOL = "miniapps.call"
        const val UNDO_LAST = "miniapps.undo"
        val METHODS = listOf(LIST_APPS, LIST_TOOLS, CALL_TOOL, UNDO_LAST)
        private val json = Door.json
    }
}
