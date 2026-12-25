package dev.miniapp.platform.connections

import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionStatus
import dev.miniapp.connections.door.ConnectionsDoor
import dev.miniapp.connections.door.WebRequest
import dev.miniapp.core.Broker
import dev.miniapp.core.Reply
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The companion's door as this app uses it. Every method may fail as a call between two apps does. */
internal interface ConnectionsPort {
    /** @param reply called at most once by a well-behaved companion, on any thread. */
    fun call(requestId: String, request: String, reply: (String?) -> Unit)

    fun get(requestId: String, request: String, reply: (String?) -> Unit)

    fun cancel(requestId: String)
}

/** What was found when the companion was looked for. */
internal sealed interface Found {
    class Ready(val port: ConnectionsPort) : Found

    /** Not on this phone. */
    data object Missing : Found

    /** An app with the companion's name that someone else signed. Nothing is sent to it. */
    data object OtherSigner : Found

    /** It answered with another [ConnectionsDoor.VERSION], so the two could misunderstand each other. */
    data object OtherVersion : Found

    /** It is there, and Android could not connect to it. */
    data object Unreachable : Found
}

/**
 * Asks the companion app, which has the internet. This app has none, so this is the only way out for a listed service
 * or an approved address. A request never says which mini-app asked.
 *
 * It trusts the companion as little as it has to: one reply for each request, of a limited length, read strictly, and
 * within a time of its own. The companion gives no receipt, and Android drops what is too large without telling.
 *
 * @param find looks for the companion, and connects if it is the right one. Called for every request.
 * @param done called after every request, so that the connection can be given up when nothing is under way.
 */
internal class CompanionBroker(
    private val find: suspend () -> Found,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val done: () -> Unit = {},
) : Broker {
    override suspend fun call(block: String, operation: String, values: JsonObject): Reply {
        val request = strict.encodeToString(BlockRequest(block, operation, values))
        // Refused here too, so that the companion's limit is never what decides.
        if (request.length > ConnectionsDoor.MAX_CALL) return Reply.Failed
        return ask(ConnectionsDoor.MAX_CALL) { port, id, reply -> port.call(id, request, reply) }
    }

    override suspend fun get(url: String, addresses: List<String>): Reply {
        val request = strict.encodeToString(WebRequest(url, addresses))
        if (request.length > ConnectionsDoor.MAX_CALL) return Reply.Failed
        return ask(ConnectionsDoor.MAX_GET_ANSWER) { port, id, reply -> port.get(id, request, reply) }
    }

    private suspend fun ask(longest: Int, send: (ConnectionsPort, String, (String?) -> Unit) -> Unit): Reply {
        try {
            val port = when (val found = find()) {
                is Found.Ready -> found.port
                Found.Missing -> return Reply.Unavailable(NEEDS_COMPANION)
                Found.OtherVersion -> return Reply.Unavailable(SAME_VERSION)
                // Nothing to tell the person that would help. It is not ours, or Android gave no connection.
                Found.OtherSigner, Found.Unreachable -> return Reply.Failed
            }
            val id = newId().take(MAX_ID)
            val text = withTimeoutOrNull(TIMEOUT_MILLIS) { one(port, id, send) }
            // Late, or the door broke. The companion is told to stop, and whatever still comes is not looked at.
            if (text == null) {
                stop(port, id)
                return Reply.Failed
            }
            return read(text, longest)
        } finally {
            done()
        }
    }

    /** Waits for the one reply. A second reply to the same request goes nowhere. */
    private suspend fun one(port: ConnectionsPort, id: String, send: (ConnectionsPort, String, (String?) -> Unit) -> Unit): String? =
        suspendCancellableCoroutine { waiting ->
            val answered = AtomicBoolean()
            // The caller gave up, for example because the page closed. The companion must not go on asking the web.
            waiting.invokeOnCancellation { stop(port, id) }
            try {
                send(port, id) { text -> if (answered.compareAndSet(false, true)) waiting.resume(text) }
            } catch (_: Exception) {
                // The companion went away or refused, which reads as no answer.
                if (answered.compareAndSet(false, true)) waiting.resume(null)
            }
        }

    private fun stop(port: ConnectionsPort, id: String) {
        try {
            port.cancel(id)
        } catch (_: Exception) {
            // It is gone, so nothing is under way there.
        }
    }

    companion object {
        /** A little more than the companion's own ten seconds, so that its answer wins when both are in time. */
        const val TIMEOUT_MILLIS = 12_000L

        /** The companion refuses a longer one. */
        const val MAX_ID = 100

        /** When the service wants fewer requests and didn't say for how long. */
        const val DEFAULT_WAIT_SECONDS = 60

        const val NEEDS_COMPANION = "This needs the MiniApps Assistant app, which isn't on this phone."
        const val SAME_VERSION = "Update MiniApps and MiniApps Assistant to the same version."

        /** A field that this version doesn't know makes the text unreadable. Nothing is guessed. */
        private val strict = Json { explicitNulls = false }

        /** Whatever is too long, unreadable or doesn't hold together is a failure. Nothing is cut to fit. */
        internal fun read(text: String, longest: Int): Reply {
            if (text.length > longest) return Reply.Failed
            val reply = try {
                strict.decodeFromString<ConnectionReply>(text)
            } catch (_: Exception) {
                return Reply.Failed
            }
            return when (reply.status) {
                ConnectionStatus.OK -> reply.data?.takeIf { reply.retryAfterSeconds == null }?.let { Reply.Ok(it) } ?: Reply.Failed
                ConnectionStatus.OFFLINE -> if (reply.data == null && reply.retryAfterSeconds == null) Reply.Offline else Reply.Failed
                ConnectionStatus.LIMITED ->
                    if (reply.data != null) Reply.Failed
                    else Reply.Limited((reply.retryAfterSeconds ?: DEFAULT_WAIT_SECONDS).coerceIn(1, 24 * 60 * 60))
                ConnectionStatus.FAILED -> Reply.Failed
            }
        }
    }
}
