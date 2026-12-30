package dev.miniapp.core

import kotlinx.serialization.json.JsonElement

/** An answer that an app keeps for a while. Each app has its own, so none learns what another one asked. */
data class CachedAnswer(
    val appId: String,
    val block: String,
    val key: String,
    val data: JsonElement,
    val fetchedAt: Long,
) {
    companion object {
        const val MAX_KEPT = 30
    }
}

enum class Outcome {
    /** Asked or read, and the answer is not in yet. It stays like this when the right went off in between. */
    SENT,
    OK,

    /** No network, so nothing was asked. The app may have been given an older answer. */
    OFFLINE,
    FAILED,
    LIMITED,

    /** A notification that was not shown, because the app had shown enough that day. */
    DROPPED,
}

/**
 * One line of an app's request log.
 *
 * @property what `weather.forecast`, `web` or `notifications`.
 * @property sent for a service the values that were sent, and for an own address all of it. Null for a phone block:
 * the log says only that it was read. Null too when nothing was sent, because the phone was offline.
 * @property times how often this happened. An answer from what was kept adds no line. It counts here, on the line of
 * the request it came from, so that a page can't push real requests out of the log.
 * @property lastAt when it happened last.
 */
data class LoggedRequest(
    val id: String,
    val appId: String,
    val at: Long,
    val what: String,
    val sent: String?,
    val outcome: Outcome,
    val times: Int = 1,
    val lastAt: Long = at,
) {
    companion object {
        const val MAX_KEPT = 50
    }
}
