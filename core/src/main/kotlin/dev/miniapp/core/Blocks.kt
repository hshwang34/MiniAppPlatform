package dev.miniapp.core

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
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
    suspend fun answer(request: PhoneRequest): Reply

    /** For an operation that keeps sending. It ends when the collector is cancelled. */
    fun watch(request: PhoneRequest): Flow<Reply> = flow { emit(answer(request)) }
}

/**
 * One load of a page, and the only way a late answer gets back to it. The page host makes one for each load and gives
 * it with every message of that load. See [MessageHandler.onMessage].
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
    FROM_CACHE,

    /** No network, so an older answer was given. */
    STALE,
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
 * the log says only that it was read.
 */
data class LoggedRequest(
    val id: String,
    val appId: String,
    val at: Long,
    val what: String,
    val sent: String?,
    val outcome: Outcome,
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

    /** A running watch ends at once. A call that waits finds out before its answer is handed over. */
    fun switchedOff(appId: String, block: String, appName: String, title: String) {
        open[appId]?.forEach { it.stopWatches(block, accessOff(appName, title)) }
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
    private var load: PageLoad? = null

    /** Tickets that have had no answer yet. */
    private val waiting = HashMap<String, Job>()

    /** Live operations, also while they wait for their first answer. */
    private val watches = HashMap<String, Watch>()

    @Volatile
    private var shown = true

    private class Watch(val job: Job, val block: String, val load: PageLoad)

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
        /** Everything that must hold when something is read, sent or handed to the page. */
        val guard: suspend (ReadTransaction) -> Unit,
    )

    /** Called with every message. The first one of a new load ends what the load before it was waiting for. */
    fun enter(from: PageLoad?) {
        if (from == null) return
        val old = synchronized(lock) {
            if (from === load) return
            load = from
            drain()
        }
        old.forEach { it.cancel() }
    }

    fun cancelAll() {
        synchronized(lock) { drain() }.forEach { it.cancel() }
    }

    private fun drain(): List<Job> = (waiting.values + watches.values.map { it.job }).also {
        waiting.clear()
        watches.clear()
    }

    fun close() {
        cancelAll()
        screens.closed(this)
    }

    /** The screen is covered or gone from view. Nothing is read or handed over until [show]. */
    fun hide() {
        shown = false
        stopWatches(null, notShown())
    }

    fun show() {
        shown = true
    }

    /** @param block null for every block. */
    fun stopWatches(block: String?, why: Refusal) {
        val stopped = synchronized(lock) { watches.filterValues { block == null || it.block == block }.toMap() }
        for ((ticket, watch) in stopped) {
            post(ticket, watch.load) { put("error", why.toError()) }
            synchronized(lock) {
                watches.remove(ticket)
                waiting.remove(ticket)
            }
            watch.job.cancel()
        }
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
        // From here on only the rounded values exist, so an exact spot can neither be sent nor kept.
        val values = operation.rounded(given)
        if (block.maxDays != null) requireDays(outside, values)
        val phone = if (block.kind != BlockKind.PHONE) null else outside.phoneBlocks[name]
            ?: refuse(RefusalCode.PHONE_UNSUPPORTED, "This phone can't give ${block.title}.")
        val guard: suspend (ReadTransaction) -> Unit = { tx ->
            live(tx)
            if (rights.useOfBlock(tx, appId, block, operationName) != Use.ALLOWED) throw accessOff(scope.app.name, block.title)
            firstDay(tx, outside, block, asked, values)
        }
        val sent = JsonObject(values.toSortedMap()).toString()
        val plan = Plan(
            what = "$name.$operationName", block = name,
            key = if (phone == null) cacheKey("$name.$operationName", sent) else null,
            sent = if (phone == null) sent else null,
            freshFor = operation.freshFor ?: 0, usableFor = operation.usableFor ?: 0,
            perHour = operation.perHour, perDay = operation.perDay, maxBytes = MAX_ANSWER_BYTES,
            problem = operation::problemWithAnswer, guard = guard,
        )
        val use = store.read { tx ->
            live(tx)
            rights.useOfBlock(tx, appId, block, operationName).also { if (it == Use.ALLOWED) requireRoom(tx, plan) }
        }
        if (use == Use.OFF) throw accessOff(scope.app.name, block.title)
        return start(outside, from, watchOf = name.takeIf { operation.live }) { ticket ->
            if (use == Use.ASK) rights.decideBlock(scope, block, operationName)
            if (phone == null) {
                fetch(plan) { outside.broker.call(name, operationName, values) }
            } else {
                val request = store.read { tx ->
                    val grant = rights.grant(tx, appId, block)
                    PhoneRequest(operationName, values, grant?.choice, firstDay(tx, outside, block, asked, values), grant?.kept)
                }
                if (operation.live) watch(ticket, plan, block, phone.watch(request)) else fetch(plan, block) { phone.answer(request) }
            }
        }
    }

    /** The days of a period must be real days, end today at the latest and not before they start. */
    private fun requireDays(outside: Outside, values: JsonObject) {
        val today = Instant.ofEpochMilli(screens.clock.wallMillis()).atZone(outside.zone()).toLocalDate()
        val from = values.day("from")
        val to = values.day("to")
        if (to != null && to.isAfter(today) || from != null && to != null && from.isAfter(to)) {
            refuse(RefusalCode.INVALID_INPUT, "The days must end today at the latest, and not before they start.")
        }
    }

    /**
     * The first day the app may read, for a block that reads days back: as many days before the person's yes as the
     * app declared. Refuses a period that starts earlier.
     */
    private suspend fun firstDay(
        tx: ReadTransaction, outside: Outside, block: Block, asked: AccessRequest, values: JsonObject,
    ): LocalDate? {
        val longest = block.maxDays ?: return null
        val grant = rights.grant(tx, appId, block) ?: return null
        requireDays(outside, values)
        val first = Instant.ofEpochMilli(grant.decidedAt).atZone(outside.zone()).toLocalDate()
            .minusDays((asked.days ?: longest).toLong())
        val from = values.day("from")
        if (from != null && from.isBefore(first)) {
            refuse(RefusalCode.INVALID_INPUT, "${scope.app.name} may read ${block.title} from $first on, not earlier.")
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
            if (rights.useOfWeb(tx, appId) != Use.ALLOWED) throw accessOff(scope.app.name, "its own address")
        }
        val plan = Plan(
            what = Grant.WEB, block = Grant.WEB, key = cacheKey(Grant.WEB, url), sent = url,
            freshFor = 0, usableFor = WEB_USABLE_SECONDS, perHour = WEB_PER_HOUR, perDay = null,
            maxBytes = MAX_WEB_BYTES, problem = { null }, guard = guard,
        )
        val use = store.read { tx ->
            live(tx)
            rights.useOfWeb(tx, appId).also { if (it == Use.ALLOWED) requireRoom(tx, plan) }
        }
        if (use == Use.OFF) throw accessOff(scope.app.name, "its own address")
        return start(outside, from, watchOf = null) {
            if (use == Use.ASK) rights.decideWeb(scope)
            fetch(plan) { outside.broker.get(url, addresses) }
        }
    }

    fun stop(params: JsonObject): JsonObject {
        requireScreen()
        val watch = params.text("watch") ?: wrong("watch", "text")
        val job = synchronized(lock) { watches.remove(watch)?.job?.also { waiting.remove(watch) } }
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
     * @param watchOf the block, for an operation that keeps sending.
     */
    private fun start(outside: Outside, from: PageLoad?, watchOf: String?, work: suspend (ticket: String) -> End?): JsonObject {
        val page = checkNotNull(from) { "The page host gave no page load, so a late answer has no way back." }
        enter(page)
        val ticket = screens.newId()
        val job = outside.scope.launch(start = CoroutineStart.LAZY) { run(ticket, page, work) }
        val refusal = synchronized(lock) {
            when {
                scope.closed || page !== load -> Refusal(RefusalCode.SESSION_CLOSED, "${scope.app.name} was closed.")
                waiting.size >= MAX_WAITING -> Refusal(
                    RefusalCode.LIMIT_REACHED, "${scope.app.name} is waiting for $MAX_WAITING answers already.",
                )
                watchOf != null && watches.size >= MAX_LIVE -> Refusal(
                    RefusalCode.LIMIT_REACHED, "${scope.app.name} can follow only $MAX_LIVE things at once.",
                )
                else -> {
                    waiting[ticket] = job
                    if (watchOf != null) watches[ticket] = Watch(job, watchOf, page)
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
            when (val end = work(ticket)) {
                is Data -> post(ticket, page) { put("result", end.toJson()) }
                is No -> post(ticket, page) { put("error", end.refusal.toError()) }
                null -> {}
            }
        } catch (e: CancellationException) {
            // The page was loaded again or closed, or the app removed. Nobody is left to tell.
            throw e
        } catch (e: Refusal) {
            post(ticket, page) { put("error", e.toError()) }
        } catch (_: Exception) {
            post(ticket, page) { put("error", failed().toError()) }
        } finally {
            synchronized(lock) {
                waiting.remove(ticket)
                watches.remove(ticket)
            }
        }
    }

    /**
     * Sends something late to the load that asked for it, and only while its ticket still counts. The first message
     * for a ticket is its answer. What a live operation sends after that is an event.
     */
    private fun post(ticket: String, page: PageLoad, body: JsonObjectBuilder.() -> Unit) {
        synchronized(lock) {
            if (page !== load || scope.closed) return
            val first = ticket in waiting
            if (!first && ticket !in watches) return
            val text = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", if (first) ANSWER else EVENT)
                putJsonObject("params") {
                    put(if (first) "ticket" else "watch", ticket)
                    body()
                }
            }.toString()
            waiting.remove(ticket)
            page.post(text)
        }
    }

    private fun Data.toJson() = buildJsonObject {
        put("data", data)
        put("fetchedAt", fetchedAt)
        put("stale", stale)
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
        return finish(plan, line, block, timed(send))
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

    private suspend fun fresh(tx: ReadTransaction, plan: Plan, now: Long): CachedAnswer? =
        plan.key?.let { tx.cached(appId, it) }?.takeIf { now - it.fetchedAt in 0 until plan.freshFor * 1000L }

    private suspend fun begin(plan: Plan): Pair<LoggedRequest, CachedAnswer?> = store.transaction { tx ->
        plan.guard(tx)
        val now = screens.clock.wallMillis()
        val line = LoggedRequest(screens.newId(), appId, now, plan.what, plan.sent, Outcome.SENT)
        val kept = fresh(tx, plan, now)
        if (kept != null) {
            tx.putLogLine(line.copy(outcome = Outcome.FROM_CACHE))
        } else {
            requireCalm(tx, plan, now)
            tx.addRequestTime(appId, plan.what, now)
            tx.putLogLine(line)
        }
        line to kept
    }

    private suspend fun finish(plan: Plan, line: LoggedRequest, block: Block?, reply: Reply): End = store.transaction { tx ->
        plan.guard(tx)
        val now = screens.clock.wallMillis()
        var end = judge(plan, reply, now)
        val outcome = when {
            end is Data -> {
                // Only a good answer is ever kept, so a failure can't take the place of an older one that still helps.
                if (plan.key != null) tx.putCached(CachedAnswer(appId, plan.block, plan.key, end.data, now))
                if (block != null && end.keep != null) rights.keep(tx, appId, block, end.keep)
                Outcome.OK
            }
            reply == Reply.Offline -> {
                // Nothing was asked, so it doesn't count.
                tx.removeRequestTime(appId, plan.what, line.at)
                val old = plan.key?.let { tx.cached(appId, it) }?.takeIf { now - it.fetchedAt in 0..plan.usableFor * 1000L }
                if (old != null) end = Data(old.data, old.fetchedAt, stale = true)
                if (old != null) Outcome.STALE else Outcome.OFFLINE
            }
            reply is Reply.Limited -> Outcome.LIMITED
            else -> Outcome.FAILED
        }
        tx.putLogLine(line.copy(outcome = outcome))
        end
    }

    /** An answer that is too large or doesn't fit the catalog is refused whole. Nothing is cut out to make it fit. */
    private fun judge(plan: Plan, reply: Reply, now: Long): End = when (reply) {
        is Reply.Ok ->
            if (reply.data.toString().encodeToByteArray().size > plan.maxBytes || plan.problem(reply.data) != null) No(failed())
            else Data(reply.data, now, stale = false, keep = reply.keep)
        Reply.Offline -> No(Refusal(RefusalCode.OFFLINE, "There is no connection right now."))
        Reply.Failed -> No(failed())
        is Reply.Limited -> No(limited(reply.retryAfterSeconds.toLong()))
        Reply.SettingOff -> No(Refusal(RefusalCode.PHONE_SETTING_OFF, "This is turned off in the phone's settings."))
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
    } catch (_: Exception) {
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
                val end = if (sent == 0) finish(plan, line, block, reply) else store.read { tx ->
                    plan.guard(tx)
                    judge(plan, reply, screens.clock.wallMillis())
                }
                when (end) {
                    is No -> throw end.refusal
                    is Data -> {
                        val page = synchronized(lock) { watches[ticket]?.load } ?: throw CancellationException("Stopped")
                        if (sent++ == 0) post(ticket, page) { put("result", end.toJson()) }
                        else post(ticket, page) { put("data", end.data) }
                    }
                }
            }
            tooSlow.cancel()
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

        /** How long an answer from an own address may still be shown when the phone is offline. */
        const val WEB_USABLE_SECONDS = 86_400
        private const val HOUR_MILLIS = 3_600_000L
        private const val DAY_MILLIS = 24 * HOUR_MILLIS

        /** The same length for every request, and nothing of the values in the key itself. */
        private fun cacheKey(what: String, values: String): String =
            MessageDigest.getInstance("SHA-256").digest("$what $values".encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }
}
