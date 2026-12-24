package dev.miniapp.assistant

import dev.miniapp.assistant.door.PhoneStep
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * The assistant that runs in the platform app on this phone. It uses the mini-apps' tools there, so only its answers
 * come here, and nothing is sent anywhere. It can't hear.
 */
class PhoneLine(private val door: PhoneDoor) : VoiceLine {
    private val happened = Channel<LineEvent>(Channel.UNLIMITED)
    private var answers = 0

    override val events = happened.receiveAsFlow()

    override suspend fun open(pass: Pass, microphone: Boolean) {
        door.newPhoneConversation()
        happened.trySend(LineEvent.Agent(AgentState.LISTENING))
    }

    /** Returns when the answer is there. Cancelling it stops the assistant. */
    override suspend fun type(text: String) = door.askPhone(text).collect { event ->
        when (event.step) {
            PhoneStep.LOADING -> happened.trySend(LineEvent.Agent(AgentState.LOADING))
            PhoneStep.THINKING -> happened.trySend(LineEvent.Agent(AgentState.THINKING))
            PhoneStep.CHANGED -> happened.trySend(LineEvent.Changed(event.notice))
            PhoneStep.ANSWERED -> {
                if (event.changed) happened.trySend(LineEvent.Changed(notice = null))
                event.text?.let { happened.trySend(LineEvent.Said("phone-${answers++}", mine = false, it, settled = true)) }
                happened.trySend(LineEvent.Failed(event.failed))
                happened.trySend(LineEvent.Agent(AgentState.LISTENING))
            }
            PhoneStep.STOPPED -> happened.trySend(LineEvent.Agent(AgentState.LISTENING))
        }
    }

    /** The assistant stops and forgets when the door closes. */
    override fun close() {
        happened.close()
    }
}
