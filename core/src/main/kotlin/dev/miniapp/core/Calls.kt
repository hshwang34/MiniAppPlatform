package dev.miniapp.core

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.BlockKind
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The calls of one visible screen that are answered later, by a ticket.
 *
 * A ticket belongs to the load of the page that asked. Its answer goes to that load's own [PageLoad] or nowhere: a
 * page that was loaded again counts its requests from 1 again, and must never get what the load before it asked for.
 */
internal class Calls(private val screens: Screens, private val scope: AppScope) {
    val appId: String get() = scope.app.appId
    private val store get() = screens.store
    private val rules get() = screens.rules

    /** Only used once [requireScreen] has found that there is something outside. */
    private val fetches by lazy {
        Fetches(scope.app, store, screens.clock, screens.newId, checkNotNull(screens.outside), rules, screens.report)
    }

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

    /**
     * The host says that this load is over, so nothing reads on for it until another page happens to send
     * something.
     */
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
        val stopped = synchronized(lock) {
            watches + waiting.filter { (ticket, call) -> ticket in asking || call.phone }
        }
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
        post(ticket, call.load, Fetched.No(why))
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
            val access = rules.list(tx, appId, scope.manifest)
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
        val call = BlockCall.of(params, scope, outside, screens.clock)
        val block = call.block
        val phone = if (block.kind != BlockKind.PHONE) null else outside.phoneBlocks[block.name]
            ?: refuse(RefusalCode.PHONE_UNSUPPORTED, "This phone can't give ${block.title}.")
        // What the phone block was asked with. An answer only counts while the person's choice is still that one.
        var request: PhoneRequest? = null
        val plan = plan(call, isPhone = phone != null) { tx ->
            live(tx)
            if (use(tx, call) != Use.ALLOWED) throw accessOff(scope.app.name, block.title)
            call.firstDay(rules.grant(tx, appId, block))
            request?.let {
                if (rules.grant(tx, appId, block)?.choice != it.choice) throw accessOff(scope.app.name, block.title)
            }
        }
        val use = store.read { tx ->
            live(tx)
            use(tx, call).also { if (it == Use.ALLOWED) fetches.requireRoom(tx, plan) }
        }
        if (use == Use.OFF) throw accessOff(scope.app.name, block.title)
        return start(outside, from, block.name, call.operation.live, phone = phone != null) { ticket ->
            if (use == Use.ASK) whileAsking(ticket) { visible ->
                screens.questions.decideBlock(scope, block, call.operation.name, visible)
            }
            if (phone == null) {
                fetches.fetch(plan) { outside.broker.call(block.name, call.operation.name, call.values) }
            } else {
                val made = store.read { tx -> call.toPhone(rules.grant(tx, appId, block)) }
                request = made
                // Android's own question, if the block has one. Like ours it waits for the person, not for the clock.
                whileAsking(ticket) { visible ->
                    visible()
                    phone.prepare(made)
                }
                if (call.operation.live) follow(ticket, plan, block, phone.watch(made))
                else fetches.fetch(plan, block) { phone.answer(made) }
            }
        }
    }

    private suspend fun use(tx: ReadTransaction, call: BlockCall) =
        rules.useOfBlock(tx, appId, call.block, call.operation.name, scope.manifest.webAddresses)

    private fun plan(call: BlockCall, isPhone: Boolean, guard: suspend (ReadTransaction) -> Unit): FetchPlan {
        val operation = call.operation
        val sent = if (isPhone) null else JsonObject(call.values.toSortedMap()).toString()
        return FetchPlan(
            what = call.what, block = call.block.name,
            key = sent?.let { Fetches.cacheKey(call.what, it) }, sent = sent,
            freshFor = operation.freshFor ?: 0, usableFor = operation.usableFor ?: 0,
            perHour = operation.perHour, perDay = operation.perDay, maxBytes = MAX_ANSWER_BYTES,
            problem = operation::problemWithAnswer, guard = guard,
            outsideText = if (operation.text) MAX_OUTSIDE_TEXT else null,
        )
    }

    suspend fun get(params: JsonObject, from: PageLoad?): JsonObject {
        val outside = requireScreen()
        val given = params.text("url") ?: wrongInput("url", "text")
        val addresses = scope.manifest.webAddresses
        if (addresses.isEmpty()) throw notDeclared(scope.app.name, "an address of its own")
        val url = webUrlBelow(given, addresses)
            ?: refuse(RefusalCode.INVALID_INPUT, "This is not below an address that ${scope.app.name} may read.")
        val guard: suspend (ReadTransaction) -> Unit = { tx ->
            live(tx)
            if (rules.useOfWeb(tx, appId, addresses) != Use.ALLOWED) throw accessOff(scope.app.name, OWN_ADDRESS)
        }
        val plan = FetchPlan(
            what = Grant.WEB, block = Grant.WEB, key = Fetches.cacheKey(Grant.WEB, url), sent = url,
            freshFor = 0, usableFor = WEB_USABLE_SECONDS, perHour = WEB_PER_HOUR, perDay = null,
            maxBytes = MAX_WEB_BYTES, problem = { null }, guard = guard,
            // Its size is limited as a whole, so no single text is cut.
            outsideText = MAX_WEB_BYTES,
        )
        val use = store.read { tx ->
            live(tx)
            rules.useOfWeb(tx, appId, addresses).also { if (it == Use.ALLOWED) fetches.requireRoom(tx, plan) }
        }
        if (use == Use.OFF) throw accessOff(scope.app.name, OWN_ADDRESS)
        return start(outside, from, Grant.WEB, live = false) { ticket ->
            if (use == Use.ASK) whileAsking(ticket) { visible -> screens.questions.decideWeb(scope, visible) }
            fetches.fetch(plan) { outside.broker.get(url, addresses) }
        }
    }

    fun stop(params: JsonObject): JsonObject {
        requireScreen()
        val watch = params.text("watch") ?: wrongInput("watch", "text")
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
        outside: Outside,
        from: PageLoad?,
        block: String,
        live: Boolean,
        phone: Boolean = false,
        work: suspend (ticket: String) -> Fetched?,
    ): JsonObject {
        val page = checkNotNull(from) { "The page host gave no page load, so a late answer has no way back." }
        val ticket = screens.newId()
        val job = outside.scope.launch(start = CoroutineStart.LAZY) { run(ticket, page, work) }
        val refusal = synchronized(lock) {
            when {
                scope.closed -> Refusal(RefusalCode.SESSION_CLOSED, "${scope.app.name} was closed.")
                page !== load -> Refusal(
                    RefusalCode.SESSION_CLOSED,
                    "This page was loaded again, so the old one gets no more answers.",
                )
                waiting.size >= MAX_WAITING -> Refusal(
                    RefusalCode.LIMIT_REACHED,
                    "${scope.app.name} is waiting for $MAX_WAITING answers already.",
                )
                live && watches.size >= MAX_LIVE -> Refusal(
                    RefusalCode.LIMIT_REACHED,
                    "${scope.app.name} can follow only $MAX_LIVE things at once.",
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

    private suspend fun run(ticket: String, page: PageLoad, work: suspend (String) -> Fetched?) {
        try {
            work(ticket)?.let { post(ticket, page, it) }
        } catch (e: CancellationException) {
            // The page was loaded again, hidden or closed, or the app removed. Whoever ended it has told the page.
            throw e
        } catch (e: Refusal) {
            post(ticket, page, Fetched.No(e))
        } catch (e: Throwable) {
            screens.report("Calls", e)
            // Also an Error, such as an answer that can't be written out. One bad answer must not end the session.
            try {
                post(ticket, page, Fetched.No(serviceFailed()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // The page can't be reached at all.
                screens.report("Calls", e)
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
    private fun post(ticket: String, page: PageLoad, end: Fetched) {
        synchronized(lock) {
            if (page !== load || scope.closed) return
            val first = ticket in waiting
            if (!first && ticket !in watches) return
            val out = if (end is Fetched.Data && !shown) Fetched.No(notShown()) else end
            val text = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", if (first) ANSWER else EVENT)
                putJsonObject("params") {
                    put(if (first) "ticket" else "watch", ticket)
                    when (out) {
                        is Fetched.No -> put("error", out.refusal.toError())
                        is Fetched.Data -> if (first) putJsonObject("result") {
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

    /** Goes on until the operation ends or the page stops it. */
    private suspend fun follow(ticket: String, plan: FetchPlan, block: Block, replies: Flow<Reply>): Fetched? {
        fetches.follow(plan, block, replies) { data ->
            val page = synchronized(lock) { watches[ticket]?.load } ?: throw CancellationException("Stopped")
            post(ticket, page, data)
        }
        return null
    }

    companion object {
        const val ANSWER = "notifications/blocks/answer"
        const val EVENT = "notifications/blocks/event"
        const val MAX_WAITING = 4
        const val MAX_LIVE = 2
        const val MAX_ANSWER_BYTES = 64 * 1024
        const val MAX_WEB_BYTES = 100 * 1024
        const val WEB_PER_HOUR = 60

        /** How long an answer from an own address may still be shown when the phone is offline. */
        const val WEB_USABLE_SECONDS = 86_400
    }
}
