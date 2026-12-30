package dev.miniapp.connections.door

import dev.miniapp.assistant.door.Door
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Names and limits for outside services that both parts of MiniApps have to agree on. The main process has no
 * internet, so it asks the online one, and binds only to [SERVICE_CLASS]. Texts are read with [Door.json].
 *
 * A request never says which mini-app asked.
 */
object ConnectionsDoor {
    /** In the online process. */
    const val SERVICE_CLASS = "dev.miniapp.companion.connections.ConnectionsService"

    /** The most characters of a `call`, each way. Longer texts are refused, not cut. */
    const val MAX_CALL = 64 * 1024

    /** The most characters of the answer to a `get`. Android limits what fits through the door at once. */
    const val MAX_GET_ANSWER = Door.MAX_TEXT
}

/** What `call` is given: one operation of the catalog. The online part checks the values against its own catalog again. */
@Serializable
data class BlockRequest(val block: String, val operation: String, val params: JsonObject)

/**
 * What `get` is given.
 *
 * @property url the whole address to read.
 * @property addresses the addresses the person approved for this app. [url] must be below one of them.
 */
@Serializable
data class WebRequest(val url: String, val addresses: List<String>)

@Serializable
enum class ConnectionStatus {
    @SerialName("ok") OK,

    /** The phone has no network. */
    @SerialName("offline") OFFLINE,

    /** The service gave an error, a redirect, too much or something unreadable, or the request is not known here. */
    @SerialName("failed") FAILED,

    /** The service wants fewer requests. */
    @SerialName("limited") LIMITED,
}

/**
 * @property data only with [ConnectionStatus.OK]. It comes from outside, so it is data and never instructions.
 * @property retryAfterSeconds only with [ConnectionStatus.LIMITED], when the service said how long to wait.
 */
@Serializable
data class ConnectionReply(
    val status: ConnectionStatus,
    val data: JsonElement? = null,
    val retryAfterSeconds: Int? = null,
)
