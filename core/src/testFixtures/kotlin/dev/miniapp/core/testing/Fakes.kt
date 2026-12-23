package dev.miniapp.core.testing

import dev.miniapp.core.AppFiles
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Clock
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Receipt
import dev.miniapp.core.Record
import dev.miniapp.core.Store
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
}

/** Keeps the same promises as the real store: one transaction at a time, and rollback on failure. */
class InMemoryStore : Store {
    private data class State(
        val apps: Map<String, InstalledApp> = emptyMap(),
        val access: Map<String, AssistantAccess> = emptyMap(),
        val records: Map<Pair<String, String>, Record> = emptyMap(),
        val receipts: List<Receipt> = emptyList(),
    )

    private val lock = Mutex()
    private var state = State()

    override suspend fun <T> transaction(block: suspend (Store.Transaction) -> T): T = lock.withLock {
        val before = state
        try {
            block(View())
        } catch (e: Throwable) {
            state = before
            throw e
        }
    }

    private inner class View : Store.Transaction {
        override suspend fun app(appId: String) = state.apps[appId]
        override suspend fun appByPackage(packageId: String) = state.apps.values.find { it.packageId == packageId }
        override suspend fun apps() = state.apps.values.sortedBy { it.name }
        override suspend fun putApp(app: InstalledApp) {
            state = state.copy(apps = state.apps + (app.appId to app))
        }

        override suspend fun access(appId: String) = state.access[appId] ?: AssistantAccess()
        override suspend fun setAccess(appId: String, access: AssistantAccess) {
            state = state.copy(access = state.access + (appId to access))
        }

        override suspend fun record(appId: String, id: String) = state.records[appId to id]
        override suspend fun records(appId: String, type: String, limit: Int) = state.records.values
            .filter { it.appId == appId && it.type == type }
            .asReversed().sortedByDescending { it.createdAt }.take(limit)
        override suspend fun countRecords(appId: String) = state.records.keys.count { it.first == appId }
        override suspend fun putRecord(record: Record) {
            state = state.copy(records = state.records + ((record.appId to record.id) to record))
        }
        override suspend fun deleteRecord(appId: String, id: String) {
            state = state.copy(records = state.records - (appId to id))
        }

        override suspend fun receipt(changeId: String) = state.receipts.find { it.changeId == changeId }
        override suspend fun receipts(limit: Int) = state.receipts.asReversed().take(limit)
        override suspend fun addReceipt(receipt: Receipt) {
            check(receipt(receipt.changeId) == null)
            state = state.copy(receipts = state.receipts + receipt)
        }
        override suspend fun markUndone(changeId: String, undoneAt: Long) {
            state = state.copy(
                receipts = state.receipts.map { if (it.changeId == changeId) it.copy(undoneAt = undoneAt) else it },
            )
        }
    }
}
