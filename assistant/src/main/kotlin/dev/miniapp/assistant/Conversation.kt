package dev.miniapp.assistant

import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.DoorDecision
import dev.miniapp.assistant.door.DoorOutcome
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorStatus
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.LocalDate

data class Words(val id: String, val mine: Boolean, val text: String, val settled: Boolean)

/** [DONE] and [FAILED] are how a typed request ended. */
enum class Stage { CONNECTING, LISTENING, THINKING, SPEAKING, DONE, FAILED, WAITING, STOPPED }

/** Why there is no conversation. Each has one thing to do about it. */
enum class Problem { LOCKED, NOT_SET_UP, PLATFORM_MISSING, OTHER_PLATFORM, OUTDATED, NO_APPS, NO_CONNECTION, CONNECTION_LOST }

data class PanelState(
    val stage: Stage = Stage.CONNECTING,
    val problem: Problem? = null,
    val words: List<Words> = emptyList(),
    val microphone: Boolean = false,
    /** Whether the agent can hear. Talking is only offered then. */
    val hears: Boolean = false,
)

/**
 * What has to be known before a conversation can start.
 *
 * @property microphone whether it may be used.
 * @property hears whether the agent could hear the last time.
 */
data class Start(val microphone: Boolean, val locked: Boolean, val setUp: Boolean, val hears: Boolean = false)

/**
 * One conversation, from opening the panel to closing it. It passes the agent's questions to the platform and
 * the platform's answers back, and keeps nothing afterwards.
 *
 * It must be used from one thread, and [scope] must run on it.
 *
 * @param onQuiet called after [QUIET_MILLIS] in which nobody said anything.
 */
class Conversation(
    private val scope: CoroutineScope,
    private val openDoor: () -> PhoneDoor,
    private val lines: VoiceLines,
    private val askForPass: suspend () -> Pass,
    private val onQuiet: () -> Unit,
    private val today: () -> LocalDate = LocalDate::now,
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

    /** The agent's calls whose changes are on the approval screen. */
    private val waiting = mutableSetOf<String>()
    private val decidedEarly = mutableSetOf<String>()
    private var beforeInterruption: AgentState? = null
    private var asked = false
    private var failed = false
    private var typed = 0

    /**
     * The person opened the panel, or asked for it again while it was open. A conversation that is under way goes
     * on, and so does a change that is still on the approval screen. A locked phone ends both.
     */
    fun shown(with: Start) {
        val underWay = talk != null && _state.value.problem == null || waiting.isNotEmpty()
        if (with.locked || !underWay) start(with) else restartQuiet()
    }

    fun start(with: Start) {
        close()
        _state.value = PanelState(microphone = with.microphone, hears = with.hears)
        when {
            with.locked -> return stop(Problem.LOCKED)
            !with.setUp -> return stop(Problem.NOT_SET_UP)
        }
        val talk = SupervisorJob(scope.coroutineContext.job).also { talk = it }
        scope.launch(talk) {
            try {
                connect(talk, with.microphone)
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

    private suspend fun connect(talk: Job, microphone: Boolean) {
        val door = openDoor().also { door = it }
        if (door.apps().apps.isEmpty()) return stop(Problem.NO_APPS)
        val line = lines.create(::answer).also { line = it }
        // Before opening, so that nothing said in between is lost.
        scope.launch(talk, CoroutineStart.UNDISPATCHED) { line.events.collect(::happened) }
        try {
            withTimeout(CONNECT_MILLIS) {
                val pass = askForPass()
                _state.update { it.copy(hears = pass.hears) }
                line.open(pass, microphone && pass.hears)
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
        waiting.clear()
        decidedEarly.clear()
        agent = null
        asked = false
        failed = false
        _state.value = PanelState()
    }

    private fun stop(problem: Problem) {
        quiet?.cancel()
        line?.close()
        line = null
        // The door stays open: a change that is still on the screen can be decided, and its outcome shown.
        _state.update { it.copy(problem = problem) }
        showStage()
    }

    fun type(text: String) {
        val said = text.trim().take(MAX_TYPED)
        val line = line ?: return
        if (said.isEmpty()) return
        show(Words("typed-${typed++}", mine = true, said, settled = true))
        // The agent says so itself only after it has read the tools.
        agent = AgentState.THINKING
        asked = true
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
            is LineEvent.Said -> show(Words(event.id, event.mine, event.text, event.settled))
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
                // First, because the approval screen needs the room, whatever else happens.
                waiting.isNotEmpty() -> Stage.WAITING
                it.problem != null -> Stage.STOPPED
                agent == AgentState.LISTENING && failed -> Stage.FAILED
                agent == AgentState.LISTENING && asked && !it.hears -> Stage.DONE
                else -> agent?.let { doing -> Stage.valueOf(doing.name) } ?: Stage.CONNECTING
            },
        )
    }

    private fun restartQuiet() {
        quiet?.cancel()
        if (_state.value.problem != null) return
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
            CALL_TOOL -> call(door, text("callId"), text("appId"), text("tool"), input.getValue("arguments").jsonObject)
            else -> throw IllegalArgumentException("Unknown request.")
        }
    }

    private suspend fun call(door: PhoneDoor, callId: String, appId: String, tool: String, arguments: JsonObject): String {
        val result = try {
            door.call(appId, tool, arguments.toString()) { scope.launch { decided(door, callId, it) } }
        } catch (_: DoorClosed) {
            DoorResult(DoorStatus.REFUSED, code = "STOPPED", message = "MiniApps stopped, so nothing was saved.")
        }
        if (result.status == DoorStatus.WAITING && !decidedEarly.remove(callId)) {
            waiting += callId
            showStage()
        }
        // The ticket stays here. The agent has no use for it.
        return json.encodeToString(DoorResult.serializer(), result.copy(ticket = null))
    }

    private suspend fun decided(from: PhoneDoor, callId: String, decision: DoorDecision) {
        // The panel was closed in the meantime, and perhaps opened again.
        if (from !== door) return
        if (!waiting.remove(callId)) decidedEarly += callId
        showStage()
        restartQuiet()
        val told = line?.let {
            try {
                it.tell(DECISION, buildJsonObject {
                    put("callId", callId)
                    put("outcome", outcomeName(decision.outcome))
                }.toString())
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        } ?: false
        // Whoever asked for it always learns what became of it, even without the agent.
        if (!told) show(Words("decision-$callId", mine = false, inWords(decision), settled = true))
    }

    private fun outcomeName(outcome: DoorOutcome) =
        (json.encodeToJsonElement(DoorOutcome.serializer(), outcome) as JsonPrimitive).content

    private fun inWords(decision: DoorDecision) = when (decision.outcome) {
        DoorOutcome.APPROVED -> "It was saved. You can undo it in Activity."
        DoorOutcome.DECLINED, DoorOutcome.EXPIRED, DoorOutcome.NOT_SHOWN, DoorOutcome.NOT_SAVED -> "Nothing was saved."
        DoorOutcome.WAITING -> "I can't tell whether that was saved. Please check Activity in MiniApps."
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
        const val DECISION = "miniapps.decision"
        private val json = Door.json
    }
}
