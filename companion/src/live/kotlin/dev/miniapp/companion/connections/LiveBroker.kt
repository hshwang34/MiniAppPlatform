package dev.miniapp.companion.connections

import android.content.Context
import android.net.ConnectivityManager
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionStatus
import dev.miniapp.connections.door.WebRequest
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The broker of every build but the test build. */
internal fun brokerOf(context: Context): Broker {
    val network = context.getSystemService(ConnectivityManager::class.java)
    return LiveBroker(isOnline = { network.activeNetwork != null })
}

/**
 * Asks outside services through [GuardedClient]. For a block it checks the values against its own catalog again,
 * lets the block's [Connector] write the request, and hands on only an answer that fits the catalog's `result`. For
 * an approved address it checks the address again and hands on the JSON it read.
 *
 * @param isOnline false when the phone has no network at all, so that nothing is tried.
 * @param web made at the first request, which is not on the main thread.
 */
internal class LiveBroker(
    private val isOnline: () -> Boolean,
    web: () -> GuardedClient = { GuardedClient() },
    catalog: () -> Catalog = { Catalog.standard },
    private val known: Map<String, Connector> = connectors,
) : Broker {
    private val web by lazy(web)
    private val catalog by lazy(catalog)

    override fun call(request: BlockRequest, asking: Asking): ConnectionReply {
        return answer {
            val block = catalog.block(request.block)?.takeIf { it.kind == BlockKind.SERVICE }
                ?: throw Refused("Not a service block.")
            val operation = block.operation(request.operation) ?: throw Refused("Not an operation of this block.")
            val connector = known[block.name] ?: throw Refused("This version can't ask that service.")
            // The platform checked them too. This app has the internet, so it trusts only its own check.
            if (operation.problemWith(request.params) != null) throw Refused("The values don't fit the catalog.")
            // Rounding twice changes nothing, and so an exact position can never leave from here.
            val values = operation.rounded(request.params)
            val address = connector.address(operation.name, values)
            if (!isOnline()) return ConnectionReply(ConnectionStatus.OFFLINE)
            val read = readJson(web.get(address, block.hosts.toSet(), connector.longestAnswer, asking))
            val answer = read as? JsonObject ?: throw Refused("The answer is not an object.")
            val data = connector.result(operation.name, values, answer)
            // Refused whole. Nothing is cut out to make it fit, or nobody would notice that the service changed.
            if (operation.problemWithAnswer(data) != null) throw Refused("The answer doesn't fit the catalog.")
            data
        }
    }

    override fun get(request: WebRequest, asking: Asking): ConnectionReply {
        return answer {
            // The platform asks for none while they are off. This app has the internet, so it trusts only its own check.
            if (!catalog.ownAddresses) throw Refused("This version reads no address of an app.")
            val address = addressToRead(request.url, request.addresses) ?: throw Refused(
                "Not below an approved address.",
            )
            if (!isOnline()) return ConnectionReply(ConnectionStatus.OFFLINE)
            val read = readJson(web.get(address, setOf(address.host), MAX_GET_BYTES, asking))
            if (read !is JsonObject && read !is JsonArray) throw Refused("The answer is not an object or a list.")
            read
        }
    }

    private inline fun answer(data: () -> JsonElement): ConnectionReply = try {
        ConnectionReply(ConnectionStatus.OK, data())
    } catch (e: Limited) {
        ConnectionReply(ConnectionStatus.LIMITED, retryAfterSeconds = e.retryAfterSeconds)
    } catch (_: NotPublic) {
        // The name was found. Where it leads is what was refused.
        failed
    } catch (e: IOException) {
        if (e is UnknownHostException || e is ConnectException || e is NoRouteToHostException) {
            // The network is there, but nothing can be reached through it.
            ConnectionReply(ConnectionStatus.OFFLINE)
        } else {
            failed
        }
    } catch (_: RuntimeException) {
        // An answer that can't be read, or a value that is not what the catalog promised.
        failed
    }

    /** @throws Refused for a text that is nested deeper than any real answer. Reading it could bring this app down. */
    private fun readJson(text: String): JsonElement {
        var depth = 0
        var inText = false
        var escaped = false
        for (letter in text) {
            when {
                escaped -> escaped = false
                inText && letter == '\\' -> escaped = true
                inText -> if (letter == '"') inText = false
                letter == '"' -> inText = true
                letter == '{' || letter == '[' -> if (++depth > MAX_DEPTH) throw Refused(
                    "The answer is nested too deep.",
                )
                letter == '}' || letter == ']' -> depth--
            }
        }
        return Json.parseToJsonElement(text).also {
            if (!plain(it)) throw Refused("The answer has a number that is none.")
        }
    }

    /**
     * False when a value is neither a text, a truth value nor a number as JSON writes them. The reader lets `NaN`
     * and a number too large to count with through, and neither can be handed on.
     */
    private fun plain(value: JsonElement): Boolean = when (value) {
        is JsonObject -> value.values.all(::plain)
        is JsonArray -> value.all(::plain)
        is JsonNull -> true
        is JsonPrimitive ->
            value.isString || value.content == "true" || value.content == "false" ||
                value.content.length <= MAX_DIGITS && number.matches(value.content) &&
                value.content.toDouble().isFinite()
    }

    private companion object {
        /** Bytes of an approved address's answer, as the plan says. What is handed on has the door's limit as well. */
        const val MAX_GET_BYTES = 100_000L
        const val MAX_DEPTH = 64
        const val MAX_DIGITS = 400
        val number = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
    }
}
