package dev.miniapp.assistant

import android.content.Context
import io.livekit.android.AudioOptions
import io.livekit.android.LiveKit
import io.livekit.android.LiveKitOverrides
import io.livekit.android.audio.NoAudioHandler
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.room.Room
import io.livekit.android.room.datastream.StreamTextOptions
import io.livekit.android.room.participant.Participant
import io.livekit.android.rpc.RpcError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Talks to the agent through a LiveKit room that only the two of them can enter. */
class LiveKitLine(
    private val context: Context,
    private val answer: suspend (method: String, payload: String) -> String,
) : VoiceLine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var room: Room? = null
    private val happened = Channel<LineEvent>(Channel.UNLIMITED)
    private val agent = MutableStateFlow<Participant?>(null)
    private var closed = false

    override val events = happened.receiveAsFlow()

    override suspend fun open(pass: Pass, microphone: Boolean) {
        val room = LiveKit.create(context.applicationContext, overrides = if (pass.hears) LiveKitOverrides() else SILENT)
            .also { room = it }
        scope.launch { room.events.collect(::noticed) }
        room.registerTextStreamHandler("lk.transcription") { stream, from ->
            val id = stream.info.attributes["lk.segment_id"] ?: stream.info.id
            val mine = from == room.localParticipant.identity
            // What the person said arrives again and again as a whole. What the agent says arrives in pieces.
            val settled = !mine || stream.info.attributes["lk.transcription_final"] == "true"
            scope.launch {
                val text = StringBuilder()
                stream.flow.collect {
                    text.append(it)
                    happened.trySend(LineEvent.Said("$mine-$id", mine, text.toString(), settled))
                }
            }
        }
        for (method in listOf(Conversation.LIST_APPS, Conversation.LIST_TOOLS, Conversation.CALL_TOOL)) {
            room.registerRpcMethod(method) { asked ->
                if (asked.callerIdentity != agent.value?.identity) throw RpcError(403, "Only the agent can ask.")
                withContext(Dispatchers.Main.immediate) { answer(method, asked.payload) }
            }
        }
        room.connect(pass.url, pass.token)
        room.remoteParticipants.values.forEach(::arrived)
        if (microphone) room.localParticipant.setMicrophoneEnabled(true)
        agent.filterNotNull().first()
    }

    private fun arrived(who: Participant) {
        if (who.kind == Participant.Kind.AGENT) {
            agent.value = who
            showState(who)
        }
    }

    private fun showState(who: Participant) {
        happened.trySend(LineEvent.Failed(who.attributes[FAILED] == "yes"))
        val state = when (who.attributes["lk.agent.state"]) {
            "listening" -> AgentState.LISTENING
            "thinking" -> AgentState.THINKING
            "speaking" -> AgentState.SPEAKING
            else -> return
        }
        happened.trySend(LineEvent.Agent(state))
    }

    private fun noticed(event: RoomEvent) {
        when (event) {
            is RoomEvent.ParticipantConnected -> arrived(event.participant)
            is RoomEvent.ParticipantAttributesChanged ->
                if (event.participant.identity == agent.value?.identity) showState(event.participant)
            is RoomEvent.ParticipantDisconnected ->
                if (event.participant.identity == agent.value?.identity) happened.trySend(LineEvent.Lost)
            is RoomEvent.Reconnecting -> happened.trySend(LineEvent.Interrupted)
            is RoomEvent.Reconnected -> happened.trySend(LineEvent.Restored)
            is RoomEvent.Disconnected -> if (!closed) happened.trySend(LineEvent.Lost)
            else -> Unit
        }
    }

    override suspend fun type(text: String) {
        val room = room ?: throw IllegalStateException("Not open yet.")
        room.localParticipant.sendText(text, StreamTextOptions(topic = "lk.chat")).getOrThrow()
    }

    override suspend fun tell(method: String, payload: String) {
        val to = agent.value?.identity ?: throw IllegalStateException("The agent is not there.")
        room!!.localParticipant.performRpc(to, method, payload)
    }

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        room?.disconnect()
        room?.release()
    }

    private companion object {
        /** The same name as in voice-agent/src/voice_agent/conversation.py. */
        const val FAILED = "miniapps.failed"

        /** Leaves the phone's sound alone. Prewarming would open the microphone, even if it is never used. */
        val SILENT = LiveKitOverrides(
            audioOptions = AudioOptions(audioHandler = NoAudioHandler(), disableAudioPrewarming = true),
        )
    }
}
