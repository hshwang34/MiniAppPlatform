package dev.miniapp.studio

import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderDoor
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.BuilderStatus
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.PairingToken
import dev.miniapp.studio.connection.Photo
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/** A computer that knows [code]. A code ends in "ok", which stands in for the real check character. */
class FakeDoor(private val real: BuilderConnection) : BuilderDoor {
    var code = "first-ok"

    /** What answers in place of the builder, or null for the builder itself. */
    var instead: DoorAnswer? = null

    /** False keeps every check waiting. */
    val answers = MutableStateFlow(true)
    var checks = 0

    override fun read(code: String) = code.trim().takeIf { it.endsWith("ok") }?.let(::PairingToken)

    override suspend fun meet(token: PairingToken) = check(known(token.secret))

    override suspend fun check(builder: KnownBuilder): DoorAnswer {
        checks++
        answers.first { it }
        return instead ?: if (builder == known(code)) DoorAnswer.Proven(builder) else DoorAnswer.OtherCode
    }

    var disconnects = 0

    override fun disconnect() {
        disconnects++
    }

    override fun connect(builder: suspend () -> KnownBuilder?): BuilderConnection = object : BuilderConnection by real {
        override val isOnPhone = false

        private suspend fun <T> open(call: suspend () -> T): T {
            val known = builder() ?: throw BuilderProblem.NotPaired()
            if (instead != null) throw BuilderProblem.Unreachable("Something else")
            if (known != known(code)) throw BuilderProblem.NotPaired()
            return call()
        }

        override suspend fun status() = open { BuilderStatus("real", real.status().designs) }

        override suspend fun start(requestId: String, text: String, photos: List<Photo>) =
            open { real.start(requestId, text, photos) }

        override suspend fun say(
            projectId: String,
            requestId: String,
            text: String,
            photos: List<Photo>,
            about: About?,
        ) = open { real.say(projectId, requestId, text, photos, about) }

        override suspend fun ready(projectId: String, requestId: String, version: String?) =
            open { real.ready(projectId, requestId, version) }

        override suspend fun choose(projectId: String, requestId: String, eventId: Int, choice: String) =
            open { real.choose(projectId, requestId, eventId, choice) }

        override fun events(projectId: String, after: Int, onOpen: () -> Unit): Flow<BuilderEvent> =
            flow { emitAll(open { real.events(projectId, after, onOpen) }) }
    }
}

/** The pairing that belongs to a code. */
fun known(code: String) = KnownBuilder(PairingToken(code), "certificate for $code")

class FakeTokens(var kept: KnownBuilder? = null) : TokenStorage {
    var fails = false

    override suspend fun read() = kept

    override suspend fun write(builder: KnownBuilder) {
        if (fails) throw IOException("Full")
        kept = builder
    }

    override suspend fun clear() {
        if (fails) throw IOException("Stuck")
        kept = null
    }
}
