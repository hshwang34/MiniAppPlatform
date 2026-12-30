package dev.miniapp.core

import dev.miniapp.catalog.Block
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement

/** How a request ended. */
internal sealed interface Fetched {
    /** @property keep see [Reply.Ok.keep]. */
    class Data(val data: JsonElement, val fetchedAt: Long, val stale: Boolean, val keep: String? = null) : Fetched
    class No(val refusal: Refusal) : Fetched
}

/** What one fetch needs to know, whether it asks a service, an own address or the phone. */
internal class FetchPlan(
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
    /**
     * For an answer that holds text from outside: the most characters one text keeps. Null for numbers and fixed
     * words.
     */
    val outsideText: Int? = null,
    /** Everything that must hold when something is read, sent or handed to the page. */
    val guard: suspend (ReadTransaction) -> Unit,
)

/**
 * Gets answers from outside for one app: from a service, an own address or the phone. Counts and logs what is asked,
 * keeps what may be shown again, and refuses an answer that doesn't fit.
 */
internal class Fetches(
    private val app: InstalledApp,
    private val store: Store,
    private val clock: Clock,
    private val newId: () -> String,
    private val outside: Outside,
    private val rules: AccessRules,
    private val report: Report,
) {
    private val appId get() = app.appId

    /**
     * One answer from a service, an own address or the phone.
     *
     * Two transactions hold every check. The first one decides whether anything is asked at all, and writes the count
     * and the log line with it. The second one checks the right, the app's revision and the mark again before the
     * answer is kept or handed over: a right that went off while the call waited means no data.
     */
    suspend fun fetch(plan: FetchPlan, block: Block? = null, send: suspend () -> Reply): Fetched {
        val (line, kept) = begin(plan)
        if (kept != null) return Fetched.Data(kept.data, kept.fetchedAt, stale = false)
        return finish(plan, line!!, block, timed(send))
    }

    /**
     * What the platform knows already is said at once and not by a ticket: a wrong period, or that the app has asked
     * often enough. Nothing is counted here. [begin] checks all of it again in the transaction that counts.
     */
    suspend fun requireRoom(tx: ReadTransaction, plan: FetchPlan) {
        plan.guard(tx)
        val now = clock.wallMillis()
        if (fresh(tx, plan, now) == null) requireCalm(tx, plan, now)
    }

    /** What was kept on another day is not fresh: an answer about days, such as a forecast, may lack today. */
    private suspend fun fresh(tx: ReadTransaction, plan: FetchPlan, now: Long): CachedAnswer? =
        plan.key?.let { tx.cached(appId, it) }?.takeIf {
            now - it.fetchedAt in 0 until plan.freshFor * 1000L && outside.dayOf(it.fetchedAt) == outside.dayOf(now)
        }

    /** @return the line of the request that is made now, or what was kept and is still fresh. */
    private suspend fun begin(plan: FetchPlan): Pair<LoggedRequest?, CachedAnswer?> = store.transaction { tx ->
        plan.guard(tx)
        val now = clock.wallMillis()
        val kept = fresh(tx, plan, now)
        if (kept != null) {
            again(tx, plan, now)
            null to kept
        } else {
            requireCalm(tx, plan, now)
            tx.addRequestTime(appId, plan.what, now)
            val line = LoggedRequest(newId(), appId, now, plan.what, plan.sent, Outcome.SENT)
            tx.putLogLine(line)
            line to null
        }
    }

    /**
     * Notes an answer that needed no request on the line of the request it came from. A page can ask for what is
     * kept as often as it likes, and that must not push real requests out of the log.
     */
    private suspend fun again(tx: Transaction, plan: FetchPlan, now: Long) {
        val line = tx.requestLog(appId).firstOrNull {
            it.what == plan.what && it.sent == plan.sent && it.sent != null
        } ?: return
        tx.putLogLine(line.copy(times = line.times + 1, lastAt = now))
    }

    /**
     * The same for a call that found the phone offline: one line for the operation, however often and with whatever
     * values.
     */
    private suspend fun offline(tx: Transaction, plan: FetchPlan, now: Long) {
        val line = tx.requestLog(appId).firstOrNull { it.what == plan.what && it.outcome == Outcome.OFFLINE }
        if (line != null) tx.putLogLine(line.copy(times = line.times + 1, lastAt = now))
        else tx.putLogLine(LoggedRequest(newId(), appId, now, plan.what, null, Outcome.OFFLINE))
    }

    private suspend fun finish(plan: FetchPlan, line: LoggedRequest, block: Block?, reply: Reply): Fetched =
        store.transaction { tx ->
            plan.guard(tx)
            val now = clock.wallMillis()
            var end = judge(plan, reply, now)
            if (reply == Reply.Offline) {
                // Nothing was asked, so it neither counts nor is a request in the log.
                tx.removeRequestTime(appId, plan.what, line.at)
                tx.deleteLogLine(appId, line.id)
                val old = plan.key?.let { tx.cached(appId, it) }?.takeIf {
                    now - it.fetchedAt in 0..plan.usableFor * 1000L
                }
                if (old != null) end = Fetched.Data(old.data, old.fetchedAt, stale = true)
                offline(tx, plan, now)
                return@transaction end
            }
            val outcome = when {
                end is Fetched.Data -> {
                    // Only a good answer is ever kept, so a failure can't take the place of an older one that still helps.
                    if (plan.key != null) tx.putCached(CachedAnswer(appId, plan.block, plan.key, end.data, now))
                    if (block != null && end.keep != null) keep(tx, block, end.keep)
                    Outcome.OK
                }
                reply is Reply.Limited -> Outcome.LIMITED
                else -> Outcome.FAILED
            }
            tx.putLogLine(line.copy(outcome = outcome))
            end
        }

    /** What a phone block chose for this app at its first answer. It is never replaced. */
    private suspend fun keep(tx: Transaction, block: Block, value: String) {
        val grant = rules.grant(tx, appId, block)?.takeIf { it.kept == null } ?: return
        if (value.length <= MAX_KEPT_CHARS) tx.putGrant(grant.copy(kept = value))
    }

    /** An answer that is too large or doesn't fit the catalog is refused whole. Nothing is cut out to make it fit. */
    private fun judge(plan: FetchPlan, reply: Reply, now: Long): Fetched = when (reply) {
        // The depth first, because writing out or checking something nested very deeply can use up the stack.
        is Reply.Ok -> if (tooDeep(reply.data, MAX_DEPTH) || !fits(plan, reply.data)) {
            Fetched.No(serviceFailed())
        } else {
            // The one place where text from outside comes in. What is kept and what a page gets is already visible.
            val data = plan.outsideText?.let { outsideText(reply.data, it) } ?: reply.data
            // A code is longer than the character it stands for, so the answer can have grown past what is allowed.
            if (data !== reply.data && !fits(plan, data)) Fetched.No(serviceFailed())
            else Fetched.Data(data, now, stale = false, keep = reply.keep)
        }
        Reply.Offline -> Fetched.No(Refusal(RefusalCode.OFFLINE, "There is no connection right now."))
        Reply.Failed -> Fetched.No(serviceFailed())
        is Reply.Limited -> Fetched.No(limited(reply.retryAfterSeconds.toLong()))
        Reply.SettingOff -> {
            val what = if (plan.block == "location") "Location" else "This"
            Fetched.No(Refusal(RefusalCode.PHONE_SETTING_OFF, "$what is turned off in the phone's settings."))
        }
        Reply.Unsupported -> Fetched.No(Refusal(RefusalCode.PHONE_UNSUPPORTED, "This phone can't do that."))
    }

    private fun fits(plan: FetchPlan, data: JsonElement) =
        data.toString().encodeToByteArray().size <= plan.maxBytes && plan.problem(data) == null

    private suspend fun requireCalm(tx: ReadTransaction, plan: FetchPlan, now: Long) {
        // A request that is exactly an hour old is out of the hour, as the wait that was told promised.
        val day = tx.requestTimes(appId, plan.what, now - DAY_MILLIS + 1)
        val hour = day.filter { it > now - HOUR_MILLIS }
        val waits = listOfNotNull(
            hour.takeIf { it.size >= plan.perHour }?.let { it[it.size - plan.perHour] + HOUR_MILLIS - now },
            day.takeIf { plan.perDay != null && it.size >= plan.perDay }
                ?.let { it[it.size - plan.perDay!!] + DAY_MILLIS - now },
        )
        if (waits.isNotEmpty()) throw limited((waits.max() + 999) / 1000)
    }

    private fun limited(seconds: Long) = Refusal(
        RefusalCode.LIMIT_REACHED,
        "${app.name} has asked for this often enough for now.",
        retryAfterSeconds = seconds.coerceIn(1, DAY_MILLIS / 1000).toInt(),
    )

    /** A call ends [CALL_MILLIS] after it was made, or after the person answered the question it had to ask. */
    private suspend fun timed(send: suspend () -> Reply): Reply = try {
        withTimeout(CALL_MILLIS) { send() }
    } catch (_: TimeoutCancellationException) {
        Reply.Failed
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (e !is Refusal) report("Fetches", e)
        Reply.Failed
    }

    /**
     * A live operation. Every answer is checked like a single one, and the rights are looked at again each time.
     *
     * @param hand gives a good answer to the page.
     */
    suspend fun follow(plan: FetchPlan, block: Block, replies: Flow<Reply>, hand: (Fetched.Data) -> Unit) {
        val (line, _) = begin(plan)
        var sent = 0
        coroutineScope {
            val tooSlow = launch {
                delay(CALL_MILLIS)
                throw serviceFailed()
            }
            replies.collect { reply ->
                tooSlow.cancel()
                val end = if (sent == 0) finish(plan, line!!, block, reply) else store.read { tx ->
                    plan.guard(tx)
                    judge(plan, reply, clock.wallMillis())
                }
                when (end) {
                    is Fetched.No -> throw end.refusal
                    is Fetched.Data -> {
                        sent++
                        hand(end)
                    }
                }
            }
            tooSlow.cancel()
        }
        // It ended without a word. The page still waits for its ticket, so it is told.
        if (sent == 0) {
            store.transaction { it.putLogLine(line!!.copy(outcome = Outcome.FAILED)) }
            throw serviceFailed()
        }
    }

    companion object {
        const val CALL_MILLIS = 10_000L

        /** How deep an answer may be nested. */
        const val MAX_DEPTH = 64
        private const val MAX_KEPT_CHARS = 100
        private const val HOUR_MILLIS = 3_600_000L
        private const val DAY_MILLIS = 24 * HOUR_MILLIS

        /** The same length for every request, and nothing of the values in the key itself. */
        fun cacheKey(what: String, values: String): String = sha256("$what $values".encodeToByteArray())
    }
}

/** The day a moment falls on, by the phone's own calendar. */
internal fun Outside.dayOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate()

internal fun serviceFailed() = Refusal(RefusalCode.SERVICE_FAILED, "This could not be loaded. Try again later.")
