package dev.miniapp.core

import dev.miniapp.catalog.firstProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    internal val report: Report,
    /** Emits when someone other than this app's open screen changed the app's data. */
    internal val changedElsewhere: Flow<Unit> = emptyFlow(),
    /**
     * The mark of the visible screen. Only a session that has it can use a block, read an address or schedule a
     * notification. A tool run and a page that only draws a tile have none, whatever their page says.
     */
    internal val calls: Calls? = null,
) {
    val app: InstalledApp get() = scope.app

    internal fun requireWriter() = writer
        ?: refuse(RefusalCode.TOOL_READ_ONLY, "This tool may only read, so it can't save anything.")

    internal suspend fun requireLive(tx: ReadTransaction) = scope.requireLive(tx)

    /**
     * Also ends every call that is still waiting, and every watch. A question that is open goes away with no
     * answer, and nothing is saved for it: leaving a screen is not the person's "Not now".
     */
    fun close() {
        scope.closed = true
        calls?.close()
    }

    /**
     * The person can't see the app's screen any more: it is covered by another screen or left. Watches end, and until
     * [show] nothing is read, sent or handed over. Not for the platform's own question or Android's, which lie over
     * the app only while the person answers them.
     */
    fun hide() {
        calls?.hide()
    }

    fun show() {
        calls?.show()
    }

    /**
     * This load of the page is over: the page is loaded again, goes elsewhere or is taken down. What it waited for
     * and what it followed ends now, and not only when the next load sends its first message. A message of this
     * load that arrives after this gets no ticket.
     */
    fun pageLoadEnded(load: PageLoad) {
        calls?.ended(load)
    }
}

/** What a session may use, shared by its reader and its writer. */
internal class AppScope(val app: InstalledApp, val manifest: Manifest, val forAssistant: Boolean) {
    @Volatile
    var closed = false

    /** Still open, and the app neither removed nor updated since. */
    suspend fun requireOpen(tx: ReadTransaction) {
        if (closed) refuse(RefusalCode.SESSION_CLOSED, "${app.name} was closed.")
        tx.requireRevision(app.appId, app.revision)
    }

    suspend fun requireLive(tx: ReadTransaction) {
        requireOpen(tx)
        if (manifest.access.none { it.capability == Manifest.RECORDS }) {
            refuse(RefusalCode.APP_ACCESS_MISSING, "${app.name} did not ask to save data.")
        }
    }

    fun requireType(type: String): DataType = manifest.dataType(type)
        ?: refuse(RefusalCode.INVALID_INPUT, "${app.name} has no data type called $type.")

    suspend fun requireRecord(
        tx: ReadTransaction,
        id: String,
        expectedVersion: Long? = null,
        type: String? = null,
    ): Record {
        val record = tx.record(app.appId, id)?.takeIf { type == null || it.type == type }
            ?: refuse(RefusalCode.RECORD_NOT_FOUND, "This item no longer exists.")
        if (expectedVersion != null && record.version != expectedVersion) {
            refuse(RefusalCode.RECORD_CHANGED, "This item has changed since it was opened.")
        }
        return record
    }
}

/** Reads one app's records. It holds only a [ReadStore], which has no way to write. */
internal class RecordReader(private val scope: AppScope, private val store: ReadStore) {

    /**
     * Newest first. Read to the end, the pages hold every record that existed all along exactly once,
     * whatever was added or deleted in between.
     */
    suspend fun list(type: String, limit: Int, cursor: String? = null): RecordPage {
        if (limit !in 1..MAX_LIST) {
            refuse(RefusalCode.INVALID_INPUT, "The limit must be between 1 and $MAX_LIST.")
        }
        val query = "list:${scope.requireType(type).name}"
        val from = cursor?.let { Cursor.decode(it, query) }
        return read { tx ->
            val stamp = tx.stamp(scope.app.appId)
            val records = tx.records(scope.app.appId, type, limit + 1, from?.position ?: RecordPosition.START)
            val shown = records.take(limit)
            val next = if (records.size <= limit) null else shown.last().let {
                Cursor(query, key = null, it.createdAt, it.id, from?.stamp ?: stamp).encode()
            }
            RecordPage(shown, next, changed = from != null && from.stamp != stamp)
        }
    }

    /** Looking through a full app takes a moment, so this stays off the caller's thread. */
    suspend fun find(query: RecordQuery): RecordPage = withContext(Dispatchers.Default) {
        read { query.run(it, scope.app.appId) }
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
    private var lastTime = 0L

    suspend fun create(type: String, data: JsonObject): RecordChange = handle { _ ->
        RecordChange(
            kind = ChangeKind.CREATE,
            recordId = newId(),
            type = type,
            typeTitle = checkData(type, data).title,
            after = Snapshot(version = 1, createdAt = nextTime(), data),
        )
    }

    /** Several records made at once keep their order. */
    private fun nextTime(): Long {
        val now = clock.wallMillis()
        lastTime = if (lastTime - now in 0..MAX_AHEAD_MILLIS) lastTime + 1 else now
        return lastTime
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

    /** Changes only the fields in [set] and [remove]. The record must be of the given [type]. */
    suspend fun change(
        type: String,
        id: String,
        expectedVersion: Long,
        set: JsonObject,
        remove: Set<String>,
    ): RecordChange = handle { tx ->
        if (set.keys.any { it in remove }) {
            refuse(RefusalCode.INVALID_INPUT, "A field can't be changed and emptied at the same time.")
        }
        val current = scope.requireRecord(tx, id, expectedVersion, type)
        val data = JsonObject(current.data + set - remove)
        if (data == current.data) refuse(RefusalCode.INVALID_INPUT, "This would not change anything.")
        RecordChange(
            kind = ChangeKind.UPDATE,
            recordId = id,
            type = type,
            typeTitle = checkData(type, data).title,
            before = current.snapshot(),
            after = Snapshot(current.version + 1, current.createdAt, data),
        )
    }

    /** @param type when given, refuses a record of any other type. */
    suspend fun delete(id: String, expectedVersion: Long, type: String? = null): RecordChange = handle { tx ->
        val current = scope.requireRecord(tx, id, expectedVersion, type)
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
        private const val MAX_AHEAD_MILLIS = 1_000L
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
    /** Set for a platform tool whose answers depend on saved data. */
    private val needsRead: Boolean = false,
    /** The platform's own tools explain their limits without blaming the app. */
    private val platformTool: Boolean = false,
    /** The person pressed a button on the app's widget. What the assistant may do says nothing about that. */
    private val byPerson: Boolean = false,
) : RecordWriter(scope, newId, clock) {
    private val lock = Mutex()
    private val staged = mutableListOf<RecordChange>()
    private var previewFields = 0
    private var previewChars = 0
    private var taken = false

    /** Set once the app asks for too much. It then holds even if the app ignores the error. */
    private var tooMuch: Refusal? = null

    /** Why an item could not be added or changed. An app that gives up can't say this itself. */
    @Volatile
    var itemExists: Refusal? = null
        private set

    suspend fun staged(): List<RecordChange> = lock.withLock {
        tooMuch?.let { throw it }
        staged.toList()
    }

    /** What was collected, once. Nothing can be added afterwards. */
    suspend fun take(): List<RecordChange> = lock.withLock {
        if (taken) return@withLock emptyList()
        taken = true
        tooMuch?.let { throw it }
        staged.toList()
    }

    override suspend fun handle(plan: suspend (ReadTransaction) -> RecordChange): RecordChange = lock.withLock {
        if (taken) refuse(RefusalCode.TOOL_READ_ONLY, "The press was already saved, so nothing more can be.")
        tooMuch?.let { throw it }
        if (staged.size >= MAX_STAGED) {
            refuseAll("${scope.app.name} tried to change more than $MAX_STAGED items at once.")
        }
        val change = store.read { tx ->
            scope.requireLive(tx)
            if (!byPerson && !tx.access(scope.app.appId).change) throw assistantChangeOff(scope.app.name)
            // Before the item is looked up, so that no answer says anything about it.
            if (needsRead && !tx.access(scope.app.appId).read) throw changeNeedsRead(scope.app.name)
            plan(tx).also { change ->
                if (staged.any { it.recordId == change.recordId }) {
                    refuse(RefusalCode.INVALID_INPUT, "One tool call can change each item only once.")
                }
                // Without read access, a different answer here would let an assistant try out what is saved
                // without limit. Then only saving can fail, which is limited. See [PendingChange.conflict].
                if (!byPerson && !tx.access(scope.app.appId).read) return@also
                val duplicate =
                    tx.findDuplicate(scope.app.appId, scope.manifest.dataTypes, staged + change) ?: return@also
                throw duplicate.refusal(mayRead = true).also { itemExists = it }
            }
        }
        val preview = change.preview(scope.manifest.dataType(change.type))
        previewFields += preview.fields.size
        previewChars += preview.length
        if (previewFields > MAX_PREVIEW_FIELDS || previewChars > MAX_PREVIEW_CHARS) {
            refuseAll(
                if (platformTool) tooLongHere(change)
                else "${scope.app.name} tried to save a change that is too large.",
            )
        }
        staged += change
        change
    }

    private fun tooLongHere(change: RecordChange) = "This ${change.typeTitle} is too long to change here."

    private fun refuseAll(reason: String): Nothing =
        throw Refusal(RefusalCode.LIMIT_REACHED, "$reason Nothing was saved.").also { tooMuch = it }

    companion object {
        const val MAX_STAGED = 20

        // Room for [MAX_STAGED] items with a dozen fields each, and still something a person can look through.
        const val MAX_PREVIEW_FIELDS = 240
        const val MAX_PREVIEW_CHARS = 10_000
    }
}
