package dev.miniapp.assistant

import dev.miniapp.assistant.door.DoorApps
import dev.miniapp.assistant.door.DoorNotice
import dev.miniapp.assistant.door.DoorResult
import dev.miniapp.assistant.door.DoorTools
import dev.miniapp.assistant.door.PhoneEvent
import dev.miniapp.assistant.door.PhoneState
import kotlinx.coroutines.flow.Flow

/** The platform, as seen from here. It decides everything; this app only asks. */
interface PhoneDoor {
    /** @throws DoorClosed */
    suspend fun apps(): DoorApps

    /** @throws DoorClosed */
    suspend fun tools(appId: String): DoorTools

    /**
     * @param requestId the same for everything that the person asked for at once.
     * @throws DoorClosed
     */
    suspend fun call(requestId: String, appId: String, tool: String, arguments: String): DoorResult

    /** @throws DoorClosed */
    suspend fun undoLast(requestId: String): DoorResult

    /**
     * For a tap of the person on Undo.
     *
     * @throws DoorClosed
     */
    suspend fun undoShown(requestId: String): DoorResult

    /**
     * Whether the assistant that runs on this phone can answer.
     *
     * @throws DoorClosed
     */
    suspend fun phoneState(): PhoneState

    /**
     * It forgets what was said before, and gets ready.
     *
     * @throws DoorClosed
     */
    suspend fun newPhoneConversation()

    /** Asks the assistant that runs on this phone, and ends after its answer. Fails with [DoorClosed]. */
    fun askPhone(words: String): Flow<PhoneEvent>

    fun close()
}

class DoorClosed(val why: Why, cause: Throwable? = null) : Exception(why.name, cause) {
    enum class Why { MISSING, OTHER_SIGNER, OUTDATED, STOPPED }
}

/**
 * Lets this phone into one conversation, once.
 *
 * @property hears whether the agent can hear. If not, this is a typed conversation and the microphone stays closed.
 */
data class Pass(val url: String, val token: String, val hears: Boolean) {
    companion object {
        /** The assistant on this phone needs none. */
        val NONE = Pass("", "", hears = false)
    }
}

/** The connection to the assistant: words, and with an agent that can hear, sound in both directions. */
interface VoiceLine {
    val events: Flow<LineEvent>

    /** Returns once the agent is there. Throws if that is not possible. */
    suspend fun open(pass: Pass, microphone: Boolean)
    suspend fun type(text: String)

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

    /** Whether the last request ended without an answer. */
    data class Failed(val yes: Boolean) : LineEvent

    /** The assistant saved something, or took it back. [notice] is for the person, unless they have it already. */
    data class Changed(val notice: DoorNotice?) : LineEvent
    data object Interrupted : LineEvent
    data object Restored : LineEvent
    data object Lost : LineEvent
}

enum class AgentState { LOADING, LISTENING, THINKING, SPEAKING }
