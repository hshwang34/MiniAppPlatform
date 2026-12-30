package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** One answer from outside the saved data: from a service through the online part, or from the phone itself. */
sealed interface Reply {
    /**
     * @property data must fit the catalog, or all of it is refused. "Nothing yet", such as no position so far, is data
     * too and not a failure. A phone block may give fewer days than were asked for.
     * @property keep for a phone block's first answer to an app: a small value to get back with every later request
     * of that app. See [Grant.kept].
     */
    data class Ok(val data: JsonElement, val keep: String? = null) : Reply

    /** No request was made, because there is no network. It doesn't count toward the app's limits. */
    data object Offline : Reply

    /** The online part gave no answer, or the service gave an error, a redirect, too much or something unreadable. */
    data object Failed : Reply

    /** The service or the phone wants fewer requests. */
    data class Limited(val retryAfterSeconds: Int) : Reply

    /** Android's own permission or switch is off. */
    data object SettingOff : Reply

    /** This phone has no such feature. */
    data object Unsupported : Reply
}

/** Sends one request to the online part, which has the internet. It is never told which app asked. */
interface Broker {
    /** @param values already checked against the catalog, with every position rounded. */
    suspend fun call(block: String, operation: String, values: JsonObject): Reply

    /** @param url already checked to lie below one of [addresses]. The online part checks that again. */
    suspend fun get(url: String, addresses: List<String>): Reply
}

/**
 * @property choice what the person chose for this app, such as `approximate`. The block must never give more than it.
 * @property firstDay for a block that reads days back: the first day this app may get.
 * @property kept what the block's first answer to this app asked to keep. See [Reply.Ok.keep].
 */
class PhoneRequest(
    val operation: String,
    val values: JsonObject,
    val choice: String?,
    val firstDay: LocalDate?,
    val kept: String?,
)

/** Answers the operations of one phone block, such as health. The gateway has checked every right before it asks. */
interface PhoneBlock {
    /**
     * What the phone itself has to ask the person before it can answer, such as Android's own permission. Called
     * after the platform's yes and before [answer], only for a screen that the person can see, and ended when that
     * screen is covered. A person may take their time: it is not part of the time a call may take.
     */
    suspend fun prepare(request: PhoneRequest) {}

    suspend fun answer(request: PhoneRequest): Reply

    /** For an operation that keeps sending. It ends when the collector is cancelled. */
    fun watch(request: PhoneRequest): Flow<Reply> = flow { emit(answer(request)) }
}

/**
 * One load of a page, and the only way a late answer gets back to it. The page host makes one for each load and gives
 * it with every message of that load. See [MessageHandler.onMessage]. One object stands for one load: the platform
 * tells loads apart by it. When the load is over, the host says so with [AppSession.pageLoadEnded].
 */
fun interface PageLoad {
    /**
     * Sends [text] to this load of the page and to no other, also not to a later load of the same page. Called from
     * any thread. It must return at once.
     */
    fun post(text: String)
}

/**
 * Everything beyond the saved data that the gateway may use. Android stays behind these.
 *
 * @param phoneBlocks by the block's name in the catalog. One that is missing answers that the phone can't do it.
 * @param scope runs what goes on after a call was answered with its ticket. It must outlive every page.
 * @param zone the phone's time zone now, for days and for the local times of notifications.
 */
class Outside(
    val broker: Broker,
    val phoneBlocks: Map<String, PhoneBlock>,
    val notifier: Notifier,
    val asker: Asker,
    val scope: CoroutineScope,
    val catalog: Catalog = Catalog.standard,
    val zone: () -> ZoneId = ZoneId::systemDefault,
)
