package dev.miniapp.companion.connections

import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl

/**
 * Knows one service block: how its request is written, and what of the service's answer becomes the catalog's
 * `result`. The address is made here, in code, from values that already passed the catalog. Nothing an app sends
 * can choose the host or the path.
 */
internal interface Connector {
    /** The block's name in the catalog. */
    val block: String

    /**
     * The most bytes of the service's own answer that are read. It may be longer than what is handed on, because a
     * service sends units and other parts that nobody here uses.
     */
    val longestAnswer: Long get() = 256 * 1024

    /** @throws Refused for an operation that this version can't ask. */
    fun address(operation: String, values: JsonObject): HttpUrl

    /**
     * What the catalog names, taken from the service's [answer]. Nothing else is copied.
     *
     * @throws Refused when the answer is not what was asked for. It is then refused whole.
     */
    fun result(operation: String, values: JsonObject, answer: JsonObject): JsonObject
}

/** Every service block that this version can ask, by name. A block that is not here fails. */
internal val connectors: Map<String, Connector> = listOf<Connector>(WeatherConnector).associateBy { it.block }
