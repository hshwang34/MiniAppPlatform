package dev.miniapp.assistant

import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorDecision
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorTools
import kotlinx.coroutines.flow.Flow

/** The platform, as seen from here. It decides everything; this app only asks. */
interface PhoneDoor {
    /** @throws DoorClosed */
    suspend fun apps(): DoorApps

    /** @throws DoorClosed */
    suspend fun tools(appId: String): DoorTools

    /**
     * @param onDecision called once, if the result says that a change is waiting.
     * @throws DoorClosed
     */
    suspend fun call(appId: String, tool: String, arguments: String, onDecision: (DoorDecision) -> Unit): DoorResult

    fun close()
}

class DoorClosed(val why: Why, cause: Throwable? = null) : Exception(why.name, cause) {
    enum class Why { MISSING, OTHER_SIGNER, OUTDATED, STOPPED }
}

/** Lets this phone into one conversation, once. */
data class Pass(val url: String, val token: String)

/** The connection to the voice agent: sound in both directions, words, and the agent's questions. */
interface VoiceLine {
    val events: Flow<LineEvent>

    /** Returns once the agent is there. Throws if that is not possible. */
    suspend fun open(pass: Pass, microphone: Boolean)
    suspend fun type(text: String)

    /** Tells the agent something. Throws if it was not received. */
    suspend fun tell(method: String, payload: String)
    fun close()
}

fun interface VoiceLines {
    /** @param answer answers what the agent asks: a method and its input. */
    fun create(answer: suspend (method: String, payload: String) -> String): VoiceLine
}

sealed interface LineEvent {
    data class Agent(val state: AgentState) : LineEvent

    /** @property id stays the same while the words of one sentence still change. */
    data class Said(val id: String, val mine: Boolean, val text: String, val settled: Boolean) : LineEvent
    data object Interrupted : LineEvent
    data object Restored : LineEvent
    data object Lost : LineEvent
}

enum class AgentState { LISTENING, THINKING, SPEAKING }
