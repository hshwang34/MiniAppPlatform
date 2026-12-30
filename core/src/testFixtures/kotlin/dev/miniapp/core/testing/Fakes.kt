package dev.miniapp.core.testing

import dev.miniapp.core.Answer
import dev.miniapp.core.AppFacts
import dev.miniapp.core.AppFiles
import dev.miniapp.core.AppNotification
import dev.miniapp.core.Asker
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Broker
import dev.miniapp.core.CachedAnswer
import dev.miniapp.core.Clock
import dev.miniapp.core.Grant
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.LoggedRequest
import dev.miniapp.core.Notifier
import dev.miniapp.core.PageLoad
import dev.miniapp.core.PhoneBlock
import dev.miniapp.core.PhoneRequest
import dev.miniapp.core.Question
import dev.miniapp.core.ReadStore
import dev.miniapp.core.ReadTransaction
import dev.miniapp.core.Receipt
import dev.miniapp.core.Record
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.Reply
import dev.miniapp.core.Store
import dev.miniapp.core.Tile
import dev.miniapp.core.Transaction
import dev.miniapp.core.UndoneBy
import dev.miniapp.core.Usage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

class FakeClock(var wall: Long = 1_000_000, var monotonic: Long = 0) : Clock {
    override fun wallMillis() = wall
    override fun monotonicMillis() = monotonic
    fun advance(millis: Long) {
        wall += millis
        monotonic += millis
    }
}

class FakeFiles : AppFiles {
    val written = mutableMapOf<Pair<String, String>, Map<String, ByteArray>>()

    override suspend fun write(appId: String, revision: String, files: Map<String, ByteArray>) {
        written[appId to revision] = files
    }

    override suspend fun deleteOtherRevisions(appId: String, keep: String) {
        written.keys.removeAll { it.first == appId && it.second != keep }
    }

    override suspend fun keepOnly(appIds: Set<String>) {
        written.keys.removeAll { it.first !in appIds }
    }
}

/** Answers what a test says, and remembers what was asked. It never learns which app asked. */
class FakeBroker : Broker {
    val calls = mutableListOf<Triple<String, String, JsonObject>>()
    val urls = mutableListOf<String>()
    var call: suspend (block: String, operation: String, values: JsonObject) -> Reply = { _, _, _ -> Reply.Failed }
    var get: suspend (url: String) -> Reply = { Reply.Failed }

    override suspend fun call(block: String, operation: String, values: JsonObject): Reply {
        calls += Triple(block, operation, values)
        return call.invoke(block, operation, values)
    }

    override suspend fun get(url: String, addresses: List<String>): Reply {
        urls += url
        return get.invoke(url)
    }
}

/**
 * A phone block that answers what a test says. [events] feeds an operation that keeps sending, unless [flow] gives
 * it something else to send.
 */
class FakePhoneBlock : PhoneBlock {
    val requests = mutableListOf<PhoneRequest>()
    var answer: suspend (PhoneRequest) -> Reply = { Reply.Unsupported }

    /** What the phone asks the person first. A test makes it wait. */
    var prepare: suspend (PhoneRequest) -> Unit = {}
    var prepared = 0
    val events = MutableSharedFlow<Reply>(extraBufferCapacity = 16)
    var watching = 0
    var flow: (() -> Flow<Reply>)? = null

    override suspend fun prepare(request: PhoneRequest) {
        prepared++
        prepare.invoke(request)
    }

    override suspend fun answer(request: PhoneRequest): Reply {
        requests += request
        return answer.invoke(request)
    }

    override fun watch(request: PhoneRequest): Flow<Reply> = flow {
        requests += request
        watching++
        try {
            (flow?.invoke() ?: events).collect { emit(it) }
        } finally {
            watching--
        }
    }
}

class FakeNotifier : Notifier {
    var allowed = true
    val scheduled = mutableListOf<AppNotification>()
    val cancelled = mutableListOf<Pair<String, String>>()
    val shown = mutableListOf<Pair<String, AppNotification>>()
    val forgotten = mutableListOf<String>()

    override suspend fun allowed() = allowed
    override suspend fun schedule(notification: AppNotification) {
        scheduled += notification
    }
    override suspend fun cancel(appId: String, id: String) {
        cancelled += appId to id
    }
    override suspend fun show(appName: String, notification: AppNotification) {
        shown += appName to notification
    }
    override suspend fun forget(appId: String) {
        forgotten += appId
    }
}

/** Keeps each question open until the test answers it, as a person would. */
class FakeAsker : Asker {
    val asked = mutableListOf<Question>()
    private var open: CompletableDeferred<Answer>? = null

    /** The question that is on the screen now, or null. */
    val question: Question? get() = if (open == null) null else asked.last()

    /** How many questions went away without an answer, because the wait for them was cancelled. */
    var closed = 0

    override suspend fun ask(question: Question): Answer {
        check(open == null) { "Two questions at once" }
        asked += question
        val answer = CompletableDeferred<Answer>()
        open = answer
        try {
            return answer.await()
        } catch (e: Throwable) {
            closed++
            throw e
        } finally {
            open = null
        }
    }

    fun answer(answer: Answer) {
        checkNotNull(open) { "No question is open" }.complete(answer)
    }
}

/** One load of a page, which keeps what it was sent later. */
class FakePageLoad : PageLoad {
    val posted = mutableListOf<String>()

    override fun post(text: String) {
        posted += text
    }
}

/** Keeps the same promises as the real store: one transaction at a time, and rollback on failure. */
class InMemoryStore : Store {
    private data class State(
        val apps: Map<String, InstalledApp> = emptyMap(),
        val access: Map<String, AssistantAccess> = emptyMap(),
        val changesTurnedOff: List<String> = emptyList(),
        val undoneBy: Map<String, UndoneBy?> = emptyMap(),
        val tiles: List<Tile> = emptyList(),
        val records: Map<Pair<String, String>, Record> = emptyMap(),
        val receipts: List<Receipt> = emptyList(),
        val grants: Map<Pair<String, String>, Grant> = emptyMap(),
        val facts: Map<String, AppFacts> = emptyMap(),
        val cached: List<CachedAnswer> = emptyList(),
        val log: List<LoggedRequest> = emptyList(),
        val requestTimes: List<Triple<String, String, Long>> = emptyList(),
        val notifications: Map<Pair<String, String>, AppNotification> = emptyMap(),
        val carried: Set<String> = emptySet(),
    )

    private val lock = Mutex()
    private var state = State()

    override suspend fun <T> transaction(block: suspend (Transaction) -> T): T = lock.withLock {
        val before = state
        try {
            block(View())
        } catch (e: Throwable) {
            state = before
            throw e
        }
    }

    override suspend fun <T> read(block: suspend (ReadTransaction) -> T): T = lock.withLock { block(View()) }

    /** What an upgrade of the platform does to an app where changes were on. */
    fun turnChangesOff(appId: String) {
        val access = state.access.getValue(appId).copy(change = false)
        state = state.copy(
            access = state.access + (appId to access),
            changesTurnedOff = state.changesTurnedOff + appId,
        )
    }

    override val readOnly = object : ReadStore {
        override suspend fun <T> read(block: suspend (ReadTransaction) -> T): T = this@InMemoryStore.read(block)
    }

    private inner class View : Transaction {
        override suspend fun app(appId: String) = state.apps[appId]
        override suspend fun appByPackage(packageId: String) = state.apps.values.find { it.packageId == packageId }
        override suspend fun apps() = state.apps.values.sortedBy { it.name }
        override suspend fun putApp(app: InstalledApp) {
            state = state.copy(apps = state.apps + (app.appId to app))
        }

        override suspend fun deleteApp(appId: String) {
            val receipts = state.receipts.filter { it.appId == appId }
            val last = receipts.lastOrNull { it.requestId != null && it.undoneAt == null }
            val older = state.receipts.take(state.receipts.indexOf(last).coerceAtLeast(0))
                .filter { it.requestId != null && it.requestId != last?.requestId && it.undoneAt == null }.toSet()
            state = state.copy(
                apps = state.apps - appId,
                access = state.access - appId,
                changesTurnedOff = state.changesTurnedOff - appId,
                undoneBy = state.undoneBy - receipts.map { it.changeId }.toSet(),
                tiles = state.tiles.filter { it.appId != appId },
                records = state.records.filterKeys { it.first != appId },
                receipts = (state.receipts - receipts.toSet())
                    .map { if (it in older) it.copy(beforeRemoved = true) else it },
                grants = state.grants.filterKeys { it.first != appId },
                facts = state.facts - appId,
                cached = state.cached.filter { it.appId != appId },
                log = state.log.filter { it.appId != appId },
                requestTimes = state.requestTimes.filter { it.first != appId },
                notifications = state.notifications.filterKeys { it.first != appId },
            )
        }

        override suspend fun grant(appId: String, block: String) = state.grants[appId to block]
        override suspend fun grants(appId: String) = state.grants.values.filter { it.appId == appId }
        override suspend fun putGrant(grant: Grant) {
            state = state.copy(grants = state.grants + ((grant.appId to grant.block) to grant))
        }
        override suspend fun deleteGrant(appId: String, block: String) {
            state = state.copy(grants = state.grants - (appId to block))
        }

        override suspend fun facts(appId: String) = state.facts[appId] ?: AppFacts()
        override suspend fun putFacts(appId: String, facts: AppFacts) {
            state = state.copy(facts = state.facts + (appId to facts))
        }

        override suspend fun cached(appId: String, key: String) =
            state.cached.find { it.appId == appId && it.key == key }
        override suspend fun putCached(answer: CachedAnswer) {
            val others = state.cached.filter { it.appId != answer.appId }
            val own = state.cached.filter { it.appId == answer.appId && it.key != answer.key } + answer
            state = state.copy(cached = others + own.takeLast(CachedAnswer.MAX_KEPT))
        }
        override suspend fun deleteCached(appId: String, block: String) {
            state = state.copy(cached = state.cached.filterNot { it.appId == appId && it.block == block })
        }

        override suspend fun requestLog(appId: String) = state.log.filter { it.appId == appId }.asReversed()
        override suspend fun putLogLine(line: LoggedRequest) {
            val others = state.log.filter { it.appId != line.appId }
            val own = state.log.filter { it.appId == line.appId }
            val next = if (own.any { it.id == line.id }) own.map { if (it.id == line.id) line else it } else own + line
            // Own addresses and everything else each keep their own newest lines.
            val kept =
                next.groupBy { it.what == Grant.WEB }.values.flatMap { it.takeLast(LoggedRequest.MAX_KEPT) }.toSet()
            state = state.copy(log = others + next.filter { it in kept })
        }
        override suspend fun deleteLogLine(appId: String, id: String) {
            state = state.copy(log = state.log.filterNot { it.appId == appId && it.id == id })
        }

        override suspend fun carried() = state.carried
        override suspend fun setCarried(kinds: Set<String>) {
            state = state.copy(carried = kinds)
        }

        override suspend fun requestTimes(appId: String, what: String, since: Long) =
            state.requestTimes.filter { it.first == appId && it.second == what && it.third >= since }
                .map { it.third }.sorted()
        override suspend fun addRequestTime(appId: String, what: String, at: Long) {
            state = state.copy(requestTimes = state.requestTimes + Triple(appId, what, at))
        }
        override suspend fun removeRequestTime(appId: String, what: String, at: Long) {
            // Only one, because two requests can be made in the same millisecond.
            val index = state.requestTimes.lastIndexOf(Triple(appId, what, at))
            if (index >= 0) state = state.copy(requestTimes = state.requestTimes.filterIndexed { i, _ -> i != index })
        }

        override suspend fun notifications(appId: String?) = state.notifications.values
            .filter { appId == null || it.appId == appId }
            .sortedWith(compareBy<AppNotification> { it.nextAt }.thenBy { it.id })
        override suspend fun putNotification(notification: AppNotification) {
            state = state.copy(
                notifications = state.notifications + ((notification.appId to notification.id) to notification),
            )
        }
        override suspend fun deleteNotification(appId: String, id: String) {
            state = state.copy(notifications = state.notifications - (appId to id))
        }

        override suspend fun access(appId: String) = state.access[appId] ?: AssistantAccess()
        override suspend fun setAccess(appId: String, access: AssistantAccess, decided: Boolean) {
            state = state.copy(
                access = state.access + (appId to access),
                changesTurnedOff = if (decided) state.changesTurnedOff - appId else state.changesTurnedOff,
            )
        }

        override suspend fun changesTurnedOff() = state.changesTurnedOff

        override suspend fun tiles() = state.tiles
        override suspend fun setTiles(tiles: List<Tile>) {
            state = state.copy(tiles = tiles)
        }

        override suspend fun record(appId: String, id: String) = state.records[appId to id]
        override suspend fun records(appId: String, type: String, limit: Int, after: RecordPosition) =
            state.records.values.filter { it.appId == appId && it.type == type }
                .filter { it.createdAt < after.createdAt || it.createdAt == after.createdAt && it.id < after.id }
                .sortedWith(compareByDescending<Record> { it.createdAt }.thenByDescending { it.id }).take(limit)
        override suspend fun recordStamp(appId: String) = state.receipts.filter { it.appId == appId }
            .let { all -> "${all.lastOrNull()?.changeId}:${all.count { it.undoneAt != null }}" }
        override suspend fun recordUsage(appId: String) = state.records.values.filter { it.appId == appId }
            .let { rows -> Usage(rows.size, rows.sumOf { it.sizeBytes.toLong() }) }
        override suspend fun putRecord(record: Record) {
            state = state.copy(records = state.records + ((record.appId to record.id) to record))
        }
        override suspend fun deleteRecord(appId: String, id: String) {
            state = state.copy(records = state.records - (appId to id))
        }

        override suspend fun receipt(changeId: String) = state.receipts.find { it.changeId == changeId }
        override suspend fun receiptSummaries(appId: String?, limit: Int) = state.receipts.asReversed()
            .filter { appId == null || it.appId == appId }.take(limit).map { it.summary }
        override suspend fun receiptUsage(appId: String) = state.receipts.filter { it.appId == appId }
            .let { rows -> Usage(rows.size, rows.sumOf { it.sizeBytes.toLong() }) }
        override suspend fun receiptsOf(requestId: String) = state.receipts.filter { it.requestId == requestId }
        override suspend fun receiptsNotUndone(appId: String) =
            state.receipts.filter { it.appId == appId && it.undoneAt == null }
        override suspend fun lastRequested() = state.receipts.lastOrNull { it.requestId != null && it.undoneAt == null }
        override suspend fun requestedSince(since: Long) =
            state.receipts.filter { it.requestId != null && it.savedAt >= since }
                .let { rows -> Usage(rows.size, rows.sumOf { it.sizeBytes.toLong() }) }
        override suspend fun deleteOldestReceipt(appId: String) {
            val oldest = state.receipts.first { it.appId == appId }
            val request = oldest.requestId.takeIf { oldest.undoneAt == null }
            state = state.copy(
                receipts = (state.receipts - oldest)
                    .map { if (request != null && it.requestId == request) it.copy(incomplete = true) else it },
            )
        }
        override suspend fun addReceipt(receipt: Receipt) {
            check(receipt(receipt.changeId) == null)
            state = state.copy(receipts = state.receipts + receipt)
        }
        override suspend fun putChanges(receipt: Receipt) {
            state = state.copy(
                receipts = state.receipts.map {
                    if (it.changeId == receipt.changeId) it.copy(changes = receipt.changes) else it
                },
            )
        }
        override suspend fun requestedKindsSince(since: Long) =
            state.receipts.filter { it.requestId != null && it.savedAt >= since }.flatMap { it.changes }.map { it.kind }
        override suspend fun undoneSince(by: UndoneBy, since: Long) = state.receipts
            .filter { state.undoneBy[it.changeId] == by && it.undoneAt!! >= since }.distinctBy { it.requestId }.size
        override suspend fun markUndone(changeId: String, undoneAt: Long, by: UndoneBy?) {
            state = state.copy(
                undoneBy = state.undoneBy + (changeId to by),
                receipts = state.receipts.map { if (it.changeId == changeId) it.copy(undoneAt = undoneAt) else it },
            )
        }
    }
}
