package dev.miniapp.core

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** One answer from outside the saved data: from a service through the companion app, or from the phone itself. */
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

    /** The companion is missing or older, or the service gave an error, a redirect, too much or something unreadable. */
    data object Failed : Reply

    /**
     * Nothing could be asked, and the person can do something about it: the companion app is missing, or the two
     * apps are of different versions. It is a failure like [Failed], with [words] in place of "try again later".
     *
     * @property words the platform's own, never anything that came from outside.
     */
    data class Unavailable(val words: String) : Reply

    /** The service or the phone wants fewer requests. */
    data class Limited(val retryAfterSeconds: Int) : Reply

    /** Android's own permission or switch is off. */
    data object SettingOff : Reply

    /** This phone has no such feature. */
    data object Unsupported : Reply
}

/** Sends one request to the companion app, which has the internet. It is never told which app asked. */
interface Broker {
    /** @param values already checked against the catalog, with every position rounded. */
    suspend fun call(block: String, operation: String, values: JsonObject): Reply

    /** @param url already checked to lie below one of [addresses]. The companion checks that again. */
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

/** An answer that an app keeps for a while. Each app has its own, so none learns what another one asked. */
data class CachedAnswer(val appId: String, val block: String, val key: String, val data: JsonElement, val fetchedAt: Long) {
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

/** The open screens, and what all their calls share. */
internal class Screens(
    val store: Store,
    val clock: Clock,
    val newId: () -> String,
    val outside: Outside?,
    val rights: Rights,
    val notifications: Notifications,
) {
    private val open = ConcurrentHashMap<String, MutableSet<Calls>>()

    fun open(scope: AppScope): Calls =
        Calls(this, scope).also { open.getOrPut(scope.app.appId) { ConcurrentHashMap.newKeySet() }.add(it) }

    fun closed(calls: Calls) {
        open[calls.appId]?.remove(calls)
    }

    fun removed(appId: String) {
        open.remove(appId)?.forEach { it.cancelAll() }
    }

    /**
     * The person changed a block's switch. With [off], everything of the block that waits or keeps sending ends at
     * once. Otherwise only what keeps sending ends, because it was started for other types or another choice. A
     * single call that waits finds out before its answer is handed over.
     */
    fun switched(appId: String, block: String, off: Boolean, why: Refusal) {
        open[appId]?.forEach { it.end(block, alsoWaiting = off, why) }
    }
}

/**
 * The calls of one visible screen that are answered later, by a ticket.
 *
 * A ticket belongs to the load of the page that asked. Its answer goes to that load's own [PageLoad] or nowhere: a
 * page that was loaded again counts its requests from 1 again, and must never get what the load before it asked for.
 */
internal class Calls(private val screens: Screens, private val scope: AppScope) {
    val appId: String get() = scope.app.appId
    private val store get() = screens.store
    private val rights get() = screens.rights

    private val lock = Any()

    /** The load of the page that is on the screen now. Only it gets tickets and questions. */
    private var load: PageLoad? = null

    /**
     * Loads that are over. The messages of a page arrive one by one and in no sure order, so one of an earlier load
     * can come after the first one of the next. It must not make the earlier load the page again.
     */
    private val over: MutableSet<PageLoad> = Collections.newSetFromMap(WeakHashMap())

    /** Tickets that have had no answer yet. */
    private val waiting = HashMap<String, Call>()

    /** Live operations, also while they wait for their first answer. */
    private val watches = HashMap<String, Call>()

    /** Tickets whose call waits for a question, open or still in the line for one. */
    private val asking = HashSet<String>()

    @Volatile
    private var shown = true

    /**
     * @property block the block's name, or `web`.
     * @property phone true for a phone block. What reads the phone ends when the screen is covered.
     */
    private class Call(val job: Job, val block: String, val load: PageLoad, val phone: Boolean)

    private sealed interface End
    private class Data(val data: JsonElement, val fetchedAt: Long, val stale: Boolean, val keep: String? = null) : End
    private class No(val refusal: Refusal) : End

    /** What one fetch needs to know, whether it asks a service, an own address or the phone. */
    private class Plan(
        val what: String,
        val block: String,
        /** Null for the phone, whose answers are never kept. */
        val key: String?,
        val sent: String?,
        val freshFor: Int,
        val usableFor: Int,
        val perHour: Int,
        val perDay: Int?,
        val maxBytes: Int,
        val problem: (JsonElement) -> String?,
        /** For an answer that holds text from outside: the most characters one text keeps. Null for numbers and fixed words. */
        val outsideText: Int? = null,
        /** Everything that must hold when something is read, sent or handed to the page. */
        val guard: suspend (ReadTransaction) -> Unit,
    )

    // Loads

    /**
     * Called with every message. The first one of a new load ends what the load before it was waiting for. A message
     * of a load that is over changes nothing.
     */
    fun enter(from: PageLoad?) {
        if (from == null) return
        val old = synchronized(lock) {
            if (from === load || from in over) return
            load?.let { over += it }
            load = from
            drain()
        }
        old.forEach { it.cancel() }
    }

    /** The host says that this load is over, so nothing reads on for it until another page happens to send something. */
    fun ended(ended: PageLoad) {
        val old = synchronized(lock) {
            over += ended
            if (ended !== load) return
            load = null
            drain()
        }
        old.forEach { it.cancel() }
    }

    fun cancelAll() {
        synchronized(lock) { drain() }.forEach { it.cancel() }
    }

    private fun drain(): List<Job> = (waiting.values + watches.values).map { it.job }.distinct().also {
        waiting.clear()
        watches.clear()
        asking.clear()
    }

    /**
     * The screen is left: the person went to another screen, or it was taken away under them. A question that is
     * open goes away, and because nobody answered it, nothing is saved, as in [hide]. Only the person's own "Not
     * now", their closing of the question, or the page loading again ([ended]) is saved as a no.
     */
    fun close() {
        val (asked, rest) = synchronized(lock) {
            val asked = waiting.filterKeys { it in asking }.values.map { it.job }.toSet()
            drain().partition { it in asked }
        }
        asked.forEach { it.cancel(ScreenHidden()) }
        rest.forEach { it.cancel() }
        screens.closed(this)
    }

    // The screen

    /**
     * The screen is covered or gone from view. Nothing is asked, read or handed over until [show]. What keeps
     * sending ends. A call that waits for a question ends too: the question goes away, and because nobody answered
     * it, nothing is saved. And a call to a phone block ends, so that nothing of the phone is still being read, and
     * nothing is left listening, for an app that nobody sees.
     */
    fun hide() {
        shown = false
        val stopped = synchronized(lock) { watches + waiting.filter { (ticket, call) -> ticket in asking || call.phone } }
        for ((ticket, call) in stopped) fail(ticket, call, notShown(), ScreenHidden())
    }

    fun show() {
        shown = true
    }

    /** Ends what the page has running for [block]. See [Screens.switched]. */
    fun end(block: String, alsoWaiting: Boolean, why: Refusal) {
        val stopped = synchronized(lock) {
            (if (alsoWaiting) waiting + watches else watches.toMap()).filterValues { it.block == block }
        }
        for ((ticket, call) in stopped) fail(ticket, call, why)
    }

    private fun fail(ticket: String, call: Call, why: Refusal, cause: CancellationException? = null) {
        post(ticket, call.load, No(why))
        synchronized(lock) {
            waiting.remove(ticket)
            watches.remove(ticket)
            asking.remove(ticket)
        }
        call.job.cancel(cause)
    }

    private fun notShown() = Refusal(RefusalCode.NEEDS_SCREEN, "${scope.app.name} is not on the screen.")

    private fun requireScreen(): Outside {
        if (!shown) throw notShown()
        return screens.outside ?: refuse(RefusalCode.PHONE_UNSUPPORTED, "This version of MiniApps can't do that.")
    }

    private suspend fun live(tx: ReadTransaction) {
        scope.requireOpen(tx)
        if (!shown) throw notShown()
    }

    // What a page may ask

    suspend fun list(): JsonObject {
        requireScreen()
        return store.read { tx ->
            live(tx)
            val access = rights.list(tx, appId, scope.manifest)
            buildJsonObject {
                putJsonArray("access") {
                    for (block in access) addJsonObject {
                        put("name", block.name)
                        putJsonArray("operations") { for (operation in block.operations) add(JsonPrimitive(operation)) }
                        put("state", block.state.name.lowercase())
                    }
                }
                put("notifications", tx.facts(appId).notificationsOn)
            }
        }
    }

    suspend fun call(params: JsonObject, from: PageLoad?): JsonObject {
        val outside = requireScreen()
        val name = params.text("block") ?: wrong("block", "text")
        val operationName = params.text("operation") ?: wrong("operation", "text")
        val given = params["params"] as? JsonObject ?: wrong("params", "an object")
        val asked = scope.manifest.block(name)?.takeIf { operationName in it.operations }
        val block = outside.catalog.block(name)
        val operation = block?.operation(operationName)
        if (asked == null || block == null || operation == null) throw notDeclared(scope.app.name, "$name.$operationName")
        if (given.sizeBytes() > MAX_VALUES_BYTES) refuse(RefusalCode.INVALID_INPUT, "These values are too long.")
        operation.problemWith(given)?.let {
            refuse(RefusalCode.INVALID_INPUT, "${operation.title} can't use these values. $it")
        }
        // From here on only the rounded values exist, so an exact spot can neither be sent nor kept. And every
        // number is in its one plain form, so that nothing of how the page wrote it reaches the key of what is
        // kept, the log or the service.
        val values = canonical(operation.rounded(given)) as JsonObject
        if (block.maxDays != null) requireDays(outside, values)
        val phone = if (block.kind != BlockKind.PHONE) null else outside.phoneBlocks[name]
            ?: refuse(RefusalCode.PHONE_UNSUPPORTED, "This phone can't give ${block.title}.")
        val addresses = scope.manifest.webAddresses
        // What the phone block was asked with. An answer only counts while the person's choice is still that one.
        var request: PhoneRequest? = null
        val guard: suspend (ReadTransaction) -> Unit = { tx ->
            live(tx)
            if (rights.useOfBlock(tx, appId, block, operationName, addresses) != Use.ALLOWED) {
                throw accessOff(scope.app.name, block.title)
            }
            firstDay(tx, outside, block, asked, operationName, values)
            request?.let { if (rights.grant(tx, appId, block)?.choice != it.choice) throw accessOff(scope.app.name, block.title) }
        }
        val sent = JsonObject(values.toSortedMap()).toString()
        val plan = Plan(
            what = "$name.$operationName", block = name,
            key = if (phone == null) cacheKey("$name.$operationName", sent) else null,
            sent = if (phone == null) sent else null,
            freshFor = operation.freshFor ?: 0, usableFor = operation.usableFor ?: 0,
            perHour = operation.perHour, perDay = operation.perDay, maxBytes = MAX_ANSWER_BYTES,
            problem = operation::problemWithAnswer, guard = guard,
            outsideText = if (operation.text) MAX_OUTSIDE_TEXT else null,
        )
        val use = store.read { tx ->
            live(tx)
            rights.useOfBlock(tx, appId, block, operationName, addresses).also { if (it == Use.ALLOWED) requireRoom(tx, plan) }
        }
        if (use == Use.OFF) throw accessOff(scope.app.name, block.title)
        return start(outside, from, name, operation.live, phone = phone != null) { ticket ->
            if (use == Use.ASK) whileAsking(ticket) { visible -> rights.decideBlock(scope, block, operationName, visible) }
            if (phone == null) {
                fetch(plan) { outside.broker.call(name, operationName, values) }
            } else {
                val made = store.read { tx ->
                    val grant = rights.grant(tx, appId, block)
                    PhoneRequest(
                        operationName, values, grant?.choice, firstDay(tx, outside, block, asked, operationName, values), grant?.kept,
                    )
                }
                request = made
                // Android's own question, if the block has one. Like ours it waits for the person and not for the clock.
                whileAsking(ticket) { visible ->
                    visible()
                    phone.prepare(made)
                }
                if (operation.live) watch(ticket, plan, block, phone.watch(made)) else fetch(plan, block) { phone.answer(made) }
            }
        }
    }

    /** The days of a period must be real days, end today at the latest and not before they start. */
    private fun requireDays(outside: Outside, values: JsonObject) {
        val today = dayOf(screens.clock.wallMillis(), outside)
        val from = values.day("from")
        val to = values.day("to")
        if (to != null && to.isAfter(today) || from != null && to != null && from.isAfter(to)) {
            refuse(RefusalCode.INVALID_INPUT, "The days must end today at the latest, and not before they start.")
        }
    }

    /**
     * The first day the app may read with [operation], for a block that reads days back: as many days as the app
     * declared before the person's yes to this operation. Refuses a period that starts earlier.
     */
    private suspend fun firstDay(
        tx: ReadTransaction, outside: Outside, block: Block, asked: AccessRequest, operation: String, values: JsonObject,
    ): LocalDate? {
        val longest = block.maxDays ?: return null
        val grant = rights.grant(tx, appId, block) ?: return null
        requireDays(outside, values)
        val first = dayOf(grant.decidedAt(operation), outside)
            .minusDays((asked.days ?: longest).toLong())
        val from = values.day("from")
        if (from != null && from.isBefore(first)) {
            refuse(RefusalCode.INVALID_INPUT, "${scope.app.name} may read this from $first on, not earlier.")
        }
        return first
    }

    /** Null when the value is not there. One that is there and is no real day is refused. */
    private fun JsonObject.day(name: String): LocalDate? = text(name)?.let {
        try {
            LocalDate.parse(it)
        } catch (_: Exception) {
            refuse(RefusalCode.INVALID_INPUT, "\"$name\" must be a day such as 2026-07-16.")
        }
    }

    suspend fun get(params: JsonObject, from: PageLoad?): JsonObject {
        val outside = requireScreen()
        val given = params.text("url") ?: wrong("url", "text")
        val addresses = scope.manifest.webAddresses
        if (addresses.isEmpty()) throw notDeclared(scope.app.name, "an address of its own")
        val url = webUrlBelow(given, addresses)
            ?: refuse(RefusalCode.INVALID_INPUT, "This is not below an address that ${scope.app.name} may read.")
        val guard: suspend (ReadTransaction) -> Unit = { tx ->
            live(tx)
            if (rights.useOfWeb(tx, appId, addresses) != Use.ALLOWED) throw accessOff(scope.app.name, "its own address")
        }
        val plan = Plan(
            what = Grant.WEB, block = Grant.WEB, key = cacheKey(Grant.WEB, url), sent = url,
            freshFor = 0, usableFor = WEB_USABLE_SECONDS, perHour = WEB_PER_HOUR, perDay = null,
            maxBytes = MAX_WEB_BYTES, problem = { null }, guard = guard,
            // Its size is limited as a whole, so no single text is cut.
            outsideText = MAX_WEB_BYTES,
        )
        val use = store.read { tx ->
            live(tx)
            rights.useOfWeb(tx, appId, addresses).also { if (it == Use.ALLOWED) requireRoom(tx, plan) }
        }
        if (use == Use.OFF) throw accessOff(scope.app.name, "its own address")
        return start(outside, from, Grant.WEB, live = false) { ticket ->
            if (use == Use.ASK) whileAsking(ticket) { visible -> rights.decideWeb(scope, visible) }
            fetch(plan) { outside.broker.get(url, addresses) }
        }
    }

    fun stop(params: JsonObject): JsonObject {
        requireScreen()
        val watch = params.text("watch") ?: wrong("watch", "text")
        val job = synchronized(lock) {
            watches.remove(watch)?.job?.also {
                waiting.remove(watch)
                asking.remove(watch)
            }
        }
        job?.cancel()
        return buildJsonObject { put("watch", watch) }
    }

    suspend fun setNotification(params: JsonObject): JsonObject {
        requireScreen()
        return screens.notifications.set(scope.app, ::live, params)
    }

    suspend fun notifications(): JsonObject {
        requireScreen()
        return screens.notifications.list(scope.app, ::live)
    }

    suspend fun cancelNotification(params: JsonObject): JsonObject {
        requireScreen()
        return screens.notifications.cancel(scope.app, ::live, params)
    }

    // Tickets

    /**
     * Answers at once with a ticket and goes on with [work] beside the page's other messages. The ticket is random
     * and made here, so a page can neither choose nor guess one.
     *
     * Only the load that is the page now gets one. This never makes [from] the page: [enter] alone does that, and it
     * refuses a load that is over.
     *
     * @param block the block's name, or `web`.
     * @param live for an operation that keeps sending.
     */
    private fun start(
        outside: Outside, from: PageLoad?, block: String, live: Boolean, phone: Boolean = false,
        work: suspend (ticket: String) -> End?,
    ): JsonObject {
        val page = checkNotNull(from) { "The page host gave no page load, so a late answer has no way back." }
        val ticket = screens.newId()
        val job = outside.scope.launch(start = CoroutineStart.LAZY) { run(ticket, page, work) }
        val refusal = synchronized(lock) {
            when {
                scope.closed -> Refusal(RefusalCode.SESSION_CLOSED, "${scope.app.name} was closed.")
                page !== load -> Refusal(RefusalCode.SESSION_CLOSED, "This page was loaded again, so the old one gets no more answers.")
                waiting.size >= MAX_WAITING -> Refusal(
                    RefusalCode.LIMIT_REACHED, "${scope.app.name} is waiting for $MAX_WAITING answers already.",
                )
                live && watches.size >= MAX_LIVE -> Refusal(
                    RefusalCode.LIMIT_REACHED, "${scope.app.name} can follow only $MAX_LIVE things at once.",
                )
                else -> {
                    val call = Call(job, block, page, phone)
                    waiting[ticket] = call
                    if (live) watches[ticket] = call
                    null
                }
            }
        }
        if (refusal != null) {
            job.cancel()
            throw refusal
        }
        job.start()
        return buildJsonObject { put("ticket", ticket) }
    }

    private suspend fun run(ticket: String, page: PageLoad, work: suspend (String) -> End?) {
        try {
            work(ticket)?.let { post(ticket, page, it) }
        } catch (e: CancellationException) {
            // The page was loaded again, hidden or closed, or the app removed. Whoever ended it has told the page.
            throw e
        } catch (e: Refusal) {
            post(ticket, page, No(e))
        } catch (_: Throwable) {
            // Also an Error, such as an answer that can't be written out. One bad answer must not end the session.
            try {
                post(ticket, page, No(failed()))
            } catch (_: Throwable) {
                // The page can't be reached at all.
            }
        } finally {
            synchronized(lock) {
                waiting.remove(ticket)
                watches.remove(ticket)
                asking.remove(ticket)
            }
        }
    }

    /**
     * Runs [ask] for a call that needs a question. While it runs, [hide] can end the call. The check it is given
     * refuses when the screen is not shown, and is made right before each question.
     */
    private suspend fun whileAsking(ticket: String, ask: suspend (visible: () -> Unit) -> Unit) {
        synchronized(lock) { asking += ticket }
        try {
            ask { if (!shown) throw notShown() }
        } finally {
            synchronized(lock) { asking -= ticket }
        }
    }

    /**
     * Sends something late to the load that asked for it, and only while that load is the page and its ticket still
     * counts. The first message for a ticket is its answer. What a live operation sends after that is an event. Data
     * goes only to a screen that the person can see.
     */
    private fun post(ticket: String, page: PageLoad, end: End) {
        synchronized(lock) {
            if (page !== load || scope.closed) return
            val first = ticket in waiting
            if (!first && ticket !in watches) return
            val out = if (end is Data && !shown) No(notShown()) else end
            val text = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", if (first) ANSWER else EVENT)
                putJsonObject("params") {
                    put(if (first) "ticket" else "watch", ticket)
                    when (out) {
                        is No -> put("error", out.refusal.toError())
                        is Data -> if (first) putJsonObject("result") {
                            put("data", out.data)
                            put("fetchedAt", out.fetchedAt)
                            put("stale", out.stale)
                        } else put("data", out.data)
                    }
                }
            }.toString()
            waiting.remove(ticket)
            page.post(text)
        }
    }

    // Fetching

    /**
     * One answer from a service, an own address or the phone.
     *
     * Two transactions hold every check. The first one decides whether anything is asked at all, and writes the count
     * and the log line with it. The second one checks the right, the app's revision and the mark again before the
     * answer is kept or handed over: a right that went off while the call waited means no data.
     */
    private suspend fun fetch(plan: Plan, block: Block? = null, send: suspend () -> Reply): End {
        val (line, kept) = begin(plan)
        if (kept != null) return Data(kept.data, kept.fetchedAt, stale = false)
        return finish(plan, line!!, block, timed(send))
    }

    /**
     * What the platform knows already is said at once and not by a ticket: a wrong period, or that the app has asked
     * often enough. Nothing is counted here. [begin] checks all of it again in the transaction that counts.
     */
    private suspend fun requireRoom(tx: ReadTransaction, plan: Plan) {
        plan.guard(tx)
        val now = screens.clock.wallMillis()
        if (fresh(tx, plan, now) == null) requireCalm(tx, plan, now)
    }

    /** What was kept on another day is not fresh: an answer about days, such as a forecast, may lack today. */
    private suspend fun fresh(tx: ReadTransaction, plan: Plan, now: Long): CachedAnswer? =
        plan.key?.let { tx.cached(appId, it) }
            ?.takeIf { now - it.fetchedAt in 0 until plan.freshFor * 1000L && dayOf(it.fetchedAt) == dayOf(now) }

    private fun dayOf(millis: Long, outside: Outside = checkNotNull(screens.outside)): LocalDate =
        Instant.ofEpochMilli(millis).atZone(outside.zone()).toLocalDate()

    /** @return the line of the request that is made now, or what was kept and is still fresh. */
    private suspend fun begin(plan: Plan): Pair<LoggedRequest?, CachedAnswer?> = store.transaction { tx ->
        plan.guard(tx)
        val now = screens.clock.wallMillis()
        val kept = fresh(tx, plan, now)
        if (kept != null) {
            again(tx, plan, now)
            null to kept
        } else {
            requireCalm(tx, plan, now)
            tx.addRequestTime(appId, plan.what, now)
            val line = LoggedRequest(screens.newId(), appId, now, plan.what, plan.sent, Outcome.SENT)
            tx.putLogLine(line)
            line to null
        }
    }

    /**
     * Notes an answer that needed no request on the line of the request it came from. A page can ask for what is
     * kept as often as it likes, and that must not push real requests out of the log.
     */
    private suspend fun again(tx: Transaction, plan: Plan, now: Long) {
        val line = tx.requestLog(appId).firstOrNull { it.what == plan.what && it.sent == plan.sent && it.sent != null } ?: return
        tx.putLogLine(line.copy(times = line.times + 1, lastAt = now))
    }

    /** The same for a call that found the phone offline: one line for the operation, however often and with whatever values. */
    private suspend fun offline(tx: Transaction, plan: Plan, now: Long) {
        val line = tx.requestLog(appId).firstOrNull { it.what == plan.what && it.outcome == Outcome.OFFLINE }
        if (line != null) tx.putLogLine(line.copy(times = line.times + 1, lastAt = now))
        else tx.putLogLine(LoggedRequest(screens.newId(), appId, now, plan.what, null, Outcome.OFFLINE))
    }

    private suspend fun finish(plan: Plan, line: LoggedRequest, block: Block?, reply: Reply): End = store.transaction { tx ->
        plan.guard(tx)
        val now = screens.clock.wallMillis()
        var end = judge(plan, reply, now)
        if (reply == Reply.Offline) {
            // Nothing was asked, so it neither counts nor is a request in the log.
            tx.removeRequestTime(appId, plan.what, line.at)
            tx.deleteLogLine(appId, line.id)
            val old = plan.key?.let { tx.cached(appId, it) }?.takeIf { now - it.fetchedAt in 0..plan.usableFor * 1000L }
            if (old != null) end = Data(old.data, old.fetchedAt, stale = true)
            offline(tx, plan, now)
            return@transaction end
        }
        val outcome = when {
            end is Data -> {
                // Only a good answer is ever kept, so a failure can't take the place of an older one that still helps.
                if (plan.key != null) tx.putCached(CachedAnswer(appId, plan.block, plan.key, end.data, now))
                if (block != null && end.keep != null) rights.keep(tx, appId, block, end.keep)
                Outcome.OK
            }
            reply is Reply.Limited -> Outcome.LIMITED
            else -> Outcome.FAILED
        }
        tx.putLogLine(line.copy(outcome = outcome))
        end
    }

    /** An answer that is too large or doesn't fit the catalog is refused whole. Nothing is cut out to make it fit. */
    private fun judge(plan: Plan, reply: Reply, now: Long): End = when (reply) {
        is Reply.Ok -> when {
            // First, because writing out or checking something nested very deeply can use up the stack.
            tooDeep(reply.data, MAX_DEPTH) -> No(failed())
            reply.data.toString().encodeToByteArray().size > plan.maxBytes -> No(failed())
            plan.problem(reply.data) != null -> No(failed())
            // The one place where text from outside comes in. What is kept and what a page gets is already visible.
            // A code is longer than the character it stands for, so the size is checked once more.
            else -> (plan.outsideText?.let { outsideText(reply.data, it) } ?: reply.data).let { data ->
                // And so can a text grow past what the catalog allows, so the catalog is asked again.
                if (data !== reply.data && (data.toString().encodeToByteArray().size > plan.maxBytes || plan.problem(data) != null)) No(failed())
                else Data(data, now, stale = false, keep = reply.keep)
            }
        }
        Reply.Offline -> No(Refusal(RefusalCode.OFFLINE, "There is no connection right now."))
        Reply.Failed -> No(failed())
        is Reply.Unavailable -> No(Refusal(RefusalCode.SERVICE_FAILED, reply.words))
        is Reply.Limited -> No(limited(reply.retryAfterSeconds.toLong()))
        Reply.SettingOff -> No(Refusal(RefusalCode.PHONE_SETTING_OFF, "${if (plan.block == "location") "Location" else "This"} is turned off in the phone's settings."))
        Reply.Unsupported -> No(Refusal(RefusalCode.PHONE_UNSUPPORTED, "This phone can't do that."))
    }

    private suspend fun requireCalm(tx: ReadTransaction, plan: Plan, now: Long) {
        // A request that is exactly an hour old is out of the hour, as the wait that was told promised.
        val day = tx.requestTimes(appId, plan.what, now - DAY_MILLIS + 1)
        val hour = day.filter { it > now - HOUR_MILLIS }
        val waits = listOfNotNull(
            hour.takeIf { it.size >= plan.perHour }?.let { it[it.size - plan.perHour] + HOUR_MILLIS - now },
            day.takeIf { plan.perDay != null && it.size >= plan.perDay }?.let { it[it.size - plan.perDay!!] + DAY_MILLIS - now },
        )
        if (waits.isNotEmpty()) throw limited((waits.max() + 999) / 1000)
    }

    private fun limited(seconds: Long) = Refusal(
        RefusalCode.LIMIT_REACHED,
        "${scope.app.name} has asked for this often enough for now.",
        retryAfterSeconds = seconds.coerceIn(1, DAY_MILLIS / 1000).toInt(),
    )

    private fun failed() = Refusal(RefusalCode.SERVICE_FAILED, "This could not be loaded. Try again later.")

    /** A call ends [CALL_MILLIS] after it was made, or after the person answered the question it had to ask. */
    private suspend fun timed(send: suspend () -> Reply): Reply = try {
        withTimeout(CALL_MILLIS) { send() }
    } catch (_: TimeoutCancellationException) {
        Reply.Failed
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        Reply.Failed
    }

    /** A live operation. Every answer is checked like a single one, and the rights are looked at again each time. */
    private suspend fun watch(ticket: String, plan: Plan, block: Block, replies: Flow<Reply>): End? {
        val (line, _) = begin(plan)
        var sent = 0
        coroutineScope {
            val tooSlow = launch {
                delay(CALL_MILLIS)
                throw failed()
            }
            replies.collect { reply ->
                tooSlow.cancel()
                val end = if (sent == 0) finish(plan, line!!, block, reply) else store.read { tx ->
                    plan.guard(tx)
                    judge(plan, reply, screens.clock.wallMillis())
                }
                when (end) {
                    is No -> throw end.refusal
                    is Data -> {
                        val page = synchronized(lock) { watches[ticket]?.load } ?: throw CancellationException("Stopped")
                        sent++
                        post(ticket, page, end)
                    }
                }
            }
            tooSlow.cancel()
        }
        // It ended without a word. The page still waits for its ticket, so it is told.
        if (sent == 0) {
            store.transaction { it.putLogLine(line!!.copy(outcome = Outcome.FAILED)) }
            throw failed()
        }
        return null
    }

    private fun wrong(name: String, expected: String): Nothing =
        refuse(RefusalCode.INVALID_INPUT, "\"$name\" must be $expected.")

    companion object {
        const val ANSWER = "notifications/blocks/answer"
        const val EVENT = "notifications/blocks/event"
        const val MAX_WAITING = 4
        const val MAX_LIVE = 2
        const val CALL_MILLIS = 10_000L
        const val MAX_VALUES_BYTES = 2 * 1024
        const val MAX_ANSWER_BYTES = 64 * 1024
        const val MAX_WEB_BYTES = 100 * 1024
        const val WEB_PER_HOUR = 60

        /** How deep an answer may be nested. */
        const val MAX_DEPTH = 64

        /** How long an answer from an own address may still be shown when the phone is offline. */
        const val WEB_USABLE_SECONDS = 86_400
        private const val HOUR_MILLIS = 3_600_000L
        private const val DAY_MILLIS = 24 * HOUR_MILLIS

        /** The same length for every request, and nothing of the values in the key itself. */
        private fun cacheKey(what: String, values: String): String =
            MessageDigest.getInstance("SHA-256").digest("$what $values".encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Every number in its one plain form: a whole number without a point or an exponent, and any other as the shortest
 * text that reads back to the same value. So `2.0`, `2e0` and `2` are the same request.
 *
 * Read as a plain number and never worked out exactly: a text such as `1e-500000000` is small to send and would need
 * more memory than the phone has. A number that is too large to be held is refused.
 */
internal fun canonical(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> JsonObject(value.mapValues { canonical(it.value) })
    is JsonArray -> JsonArray(value.map(::canonical))
    is JsonPrimitive -> if (value.isString || value.content in NOT_NUMBERS) value else {
        val number = value.content.toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: refuse(RefusalCode.INVALID_INPUT, "One of the numbers is too large.")
        if (number == Math.rint(number) && Math.abs(number) < WHOLE_BELOW) JsonPrimitive(number.toLong())
        else JsonPrimitive(number)
    }
}

private val NOT_NUMBERS = setOf("true", "false", "null")

/** Up to here a whole number is held exactly. */
private const val WHOLE_BELOW = 9.0e15

/** True when [value] is nested more than [max] deep. It walks level by level, so it needs no stack itself. */
internal fun tooDeep(value: JsonElement, max: Int): Boolean {
    var level = listOf(value)
    var depth = 0
    while (level.isNotEmpty()) {
        if (++depth > max) return true
        level = level.flatMap {
            when (it) {
                is JsonObject -> it.values
                is JsonArray -> it
                else -> emptyList()
            }
        }
    }
    return false
}
