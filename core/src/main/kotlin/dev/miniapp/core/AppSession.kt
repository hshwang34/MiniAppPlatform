package dev.miniapp.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * One running copy of a mini-app. The platform creates it and ties it to one WebView, so the app and
 * its rights come from here and never from anything the app sends.
 *
 * @property writer null for a read-only tool, which therefore has no way to write.
 */
class AppSession internal constructor(
    private val scope: AppScope,
    internal val reader: RecordReader,
    internal val writer: RecordWriter?,
) {
    val app: InstalledApp get() = scope.app

    fun close() {
        scope.closed = true
    }
}

/** What a session may use, shared by its reader and its writer. */
internal class AppScope(val app: InstalledApp, val manifest: Manifest, val forAssistant: Boolean) {
    @Volatile
    var closed = false

    suspend fun requireLive(tx: ReadTransaction) {
        if (closed) refuse(RefusalCode.SESSION_CLOSED, "${app.name} was closed.")
        tx.requireRevision(app.appId, app.revision)
        if (manifest.access.none { it.capability == Manifest.RECORDS }) {
            refuse(RefusalCode.APP_ACCESS_MISSING, "${app.name} did not ask to save data.")
        }
    }

    fun requireType(type: String): DataType = manifest.dataType(type)
        ?: refuse(RefusalCode.INVALID_INPUT, "${app.name} has no data type called $type.")

    suspend fun requireRecord(tx: ReadTransaction, id: String, expectedVersion: Long? = null): Record {
        val record = tx.record(app.appId, id)
            ?: refuse(RefusalCode.RECORD_NOT_FOUND, "This item no longer exists.")
        if (expectedVersion != null && record.version != expectedVersion) {
            refuse(RefusalCode.RECORD_CHANGED, "This item has changed since it was opened.")
        }
        return record
    }
}

/** Reads one app's records. It holds only a [ReadStore], which has no way to write. */
internal class RecordReader(private val scope: AppScope, private val store: ReadStore) {

    suspend fun list(type: String, limit: Int): List<Record> {
        if (limit !in 1..MAX_LIST) {
            refuse(RefusalCode.INVALID_INPUT, "The limit must be between 1 and $MAX_LIST.")
        }
        return read { it.records(scope.app.appId, scope.requireType(type).name, limit) }
    }

    suspend fun get(id: String): Record = read { scope.requireRecord(it, id) }

    private suspend fun <T> read(block: suspend (ReadTransaction) -> T): T = store.read { tx ->
        scope.requireLive(tx)
        if (scope.forAssistant && !tx.access(scope.app.appId).read) throw assistantReadOff(scope.app.name)
        block(tx)
    }

    companion object {
        const val MAX_LIST = 200
    }
}

/** Checks each requested write and turns it into a [RecordChange]. Subclasses decide what happens to it. */
internal abstract class RecordWriter(
    protected val scope: AppScope,
    private val newId: () -> String,
    private val clock: Clock,
) {
    suspend fun create(type: String, data: JsonObject): RecordChange = handle { _ ->
        RecordChange(
            kind = ChangeKind.CREATE,
            recordId = newId(),
            type = type,
            typeTitle = checkData(type, data).title,
            after = Snapshot(version = 1, createdAt = clock.wallMillis(), data),
        )
    }

    suspend fun update(id: String, expectedVersion: Long, data: JsonObject): RecordChange = handle { tx ->
        val current = scope.requireRecord(tx, id, expectedVersion)
        RecordChange(
            kind = ChangeKind.UPDATE,
            recordId = id,
            type = current.type,
            typeTitle = checkData(current.type, data).title,
            before = current.snapshot(),
            after = Snapshot(current.version + 1, current.createdAt, data),
        )
    }

    suspend fun delete(id: String, expectedVersion: Long): RecordChange = handle { tx ->
        val current = scope.requireRecord(tx, id, expectedVersion)
        RecordChange(
            kind = ChangeKind.DELETE,
            recordId = id,
            type = current.type,
            typeTitle = scope.manifest.dataType(current.type)?.title ?: current.type,
            before = current.snapshot(),
        )
    }

    protected abstract suspend fun handle(plan: suspend (ReadTransaction) -> RecordChange): RecordChange

    private fun checkData(type: String, data: JsonObject): DataType {
        val dataType = scope.requireType(type)
        if (data.sizeBytes() > MAX_RECORD_BYTES) {
            refuse(RefusalCode.LIMIT_REACHED, "This ${dataType.title} is too large to save.")
        }
        firstProblem(dataType.schema, data)?.let {
            refuse(RefusalCode.INVALID_INPUT, "This ${dataType.title} is not valid. $it")
        }
        return dataType
    }

    private fun Record.snapshot() = Snapshot(version, createdAt, data)

    companion object {
        const val MAX_RECORD_BYTES = 64 * 1024
    }
}

/** The person is using the app's own screen, so changes are saved straight away. */
internal class SavingWriter(
    scope: AppScope,
    newId: () -> String,
    clock: Clock,
    private val store: Store,
    private val save: suspend (Transaction, RecordChange) -> Unit,
    private val saved: () -> Unit,
) : RecordWriter(scope, newId, clock) {

    override suspend fun handle(plan: suspend (ReadTransaction) -> RecordChange): RecordChange =
        store.transaction { tx ->
            scope.requireLive(tx)
            plan(tx).also { save(tx, it) }
        }.also { saved() }
}

/** The assistant called a changing tool. Changes are only collected; a [ReadStore] can't save them. */
internal class StagingWriter(
    scope: AppScope,
    newId: () -> String,
    clock: Clock,
    private val store: ReadStore,
) : RecordWriter(scope, newId, clock) {
    private val lock = Mutex()
    private val staged = mutableListOf<RecordChange>()
    private var previewFields = 0
    private var previewChars = 0

    /** Set once the app asks for too much. It then holds even if the app ignores the error. */
    private var tooMuch: Refusal? = null

    suspend fun staged(): List<RecordChange> = lock.withLock {
        tooMuch?.let { throw it }
        staged.toList()
    }

    override suspend fun handle(plan: suspend (ReadTransaction) -> RecordChange): RecordChange = lock.withLock {
        tooMuch?.let { throw it }
        if (staged.size >= MAX_STAGED) {
            refuseAll("${scope.app.name} tried to change more than $MAX_STAGED items at once.")
        }
        val change = store.read { tx ->
            scope.requireLive(tx)
            if (!tx.access(scope.app.appId).change) throw assistantChangeOff(scope.app.name)
            plan(tx)
        }
        if (staged.any { it.recordId == change.recordId }) {
            refuse(RefusalCode.INVALID_INPUT, "One tool call can change each item only once.")
        }
        val preview = change.preview(scope.manifest.dataType(change.type))
        previewFields += preview.fields.size
        previewChars += preview.length
        if (previewFields > MAX_PREVIEW_FIELDS || previewChars > MAX_PREVIEW_CHARS) {
            refuseAll("${scope.app.name} proposed a change that is too large to check on one screen.")
        }
        staged += change
        change
    }

    private fun refuseAll(reason: String): Nothing =
        throw Refusal(RefusalCode.LIMIT_REACHED, "$reason Nothing was saved.").also { tooMuch = it }

    companion object {
        const val MAX_STAGED = 20

        // What a person can reasonably check within the 60 seconds before a change expires.
        const val MAX_PREVIEW_FIELDS = 60
        const val MAX_PREVIEW_CHARS = 10_000
    }
}
