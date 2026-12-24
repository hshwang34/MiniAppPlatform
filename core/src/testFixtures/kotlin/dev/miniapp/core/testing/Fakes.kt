package dev.miniapp.core.testing

import dev.miniapp.core.AppFiles
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Clock
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Receipt
import dev.miniapp.core.Record
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.ReadStore
import dev.miniapp.core.ReadTransaction
import dev.miniapp.core.Store
import dev.miniapp.core.Tile
import dev.miniapp.core.Transaction
import dev.miniapp.core.Usage
import dev.miniapp.core.UndoneBy
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
            access = state.access + (appId to access), changesTurnedOff = state.changesTurnedOff + appId,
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
            )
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
        override suspend fun lastRequested() =
            state.receipts.lastOrNull { it.requestId != null && it.undoneAt == null }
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
