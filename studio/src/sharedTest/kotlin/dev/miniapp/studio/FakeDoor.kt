package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderDoor
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.BuilderStatus
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.PairingToken
import dev.miniapp.studio.connection.Photo
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/** A computer that knows [code]. A code ends in "ok", which stands in for the real check character. */
class FakeDoor(private val builder: BuilderConnection) : BuilderDoor {
    var code = "first-ok"

    /** What answers in place of the builder, or null for the builder itself. */
    var instead: DoorAnswer? = null

    /** False keeps every check waiting. */
    val answers = MutableStateFlow(true)
    var checks = 0

    override fun read(code: String) = code.trim().takeIf { it.endsWith("ok") }?.let(::PairingToken)

    override suspend fun check(token: PairingToken): DoorAnswer {
        checks++
        answers.first { it }
        return instead ?: if (token.secret == code) DoorAnswer.PROVEN else DoorAnswer.OTHER_CODE
    }

    override fun connect(token: suspend () -> PairingToken?): BuilderConnection = object : BuilderConnection by builder {
        override val isOnPhone = false

        private suspend fun <T> open(call: suspend () -> T): T {
            val known = token() ?: throw BuilderProblem.NotPaired()
            if (instead != null) throw BuilderProblem.Unreachable("Something else")
            if (known.secret != code) throw BuilderProblem.NotPaired()
            return call()
        }

        override suspend fun status() = open { BuilderStatus("real") }

        override suspend fun start(requestId: String, text: String, photos: List<Photo>) =
            open { builder.start(requestId, text, photos) }

        override suspend fun say(projectId: String, requestId: String, text: String, photos: List<Photo>) =
            open { builder.say(projectId, requestId, text, photos) }

        override suspend fun choose(projectId: String, requestId: String, eventId: Int, choice: String) =
            open { builder.choose(projectId, requestId, eventId, choice) }

        override fun events(projectId: String, after: Int, onOpen: () -> Unit): Flow<BuilderEvent> =
            flow { emitAll(open { builder.events(projectId, after, onOpen) }) }
    }
}

class FakeTokens(var kept: PairingToken? = null) : TokenStorage {
    var fails = false

    override suspend fun read() = kept

    override suspend fun write(token: PairingToken) {
        if (fails) throw IOException("Full")
        kept = token
    }

    override suspend fun clear() {
        if (fails) throw IOException("Stuck")
        kept = null
    }
}
