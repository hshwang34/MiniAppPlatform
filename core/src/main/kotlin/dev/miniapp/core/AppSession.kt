package dev.miniapp.core

import kotlinx.serialization.json.JsonObject

internal sealed interface SessionMode {
    /** The person is using the app's own screen. */
    data object Touch : SessionMode

    /** The assistant called a read-only tool. Every write is refused, whatever the app's code tries. */
    data object AssistantRead : SessionMode

    /** The assistant called a changing tool. Writes are collected here and none are saved. */
    class AssistantChange(val staged: MutableList<RecordChange> = mutableListOf()) : SessionMode
}

/**
 * One running copy of a mini-app. The platform creates it and ties it to one WebView, so the app and
 * its rights come from here and never from anything the app sends.
 */
class AppSession internal constructor(
    private val gateway: Gateway,
    val app: InstalledApp,
    private val manifest: Manifest,
    private val mode: SessionMode,
) {
    @Volatile
    private var closed = false

    fun close() {
        closed = true
    }

    internal suspend fun list(type: String, limit: Int): List<Record> {
        if (limit !in 1..MAX_LIST) {
            refuse(RefusalCode.INVALID_INPUT, "The limit must be between 1 and $MAX_LIST.")
        }
        return gateway.store.transaction { tx ->
            requireRead(tx)
            tx.records(app.appId, requireType(type).name, limit)
        }
    }

    internal suspend fun get(id: String): Record = gateway.store.transaction { tx ->
        requireRead(tx)
        tx.requireRecord(id)
    }

    internal suspend fun create(type: String, data: JsonObject): RecordChange = write { _ ->
        RecordChange(
            kind = ChangeKind.CREATE,
            recordId = gateway.newRecordId(),
            type = type,
            typeTitle = checkData(type, data).title,
            after = Snapshot(version = 1, createdAt = gateway.wallMillis(), data),
        )
    }

    internal suspend fun update(id: String, expectedVersion: Long, data: JsonObject): RecordChange = write { tx ->
        val current = tx.requireRecord(id, expectedVersion)
        RecordChange(
            kind = ChangeKind.UPDATE,
            recordId = id,
            type = current.type,
            typeTitle = checkData(current.type, data).title,
            before = current.snapshot(),
            after = Snapshot(current.version + 1, current.createdAt, data),
        )
    }

    internal suspend fun delete(id: String, expectedVersion: Long): RecordChange = write { tx ->
        val current = tx.requireRecord(id, expectedVersion)
        RecordChange(
            kind = ChangeKind.DELETE,
            recordId = id,
            type = current.type,
            typeTitle = manifest.dataType(current.type)?.title ?: current.type,
            before = current.snapshot(),
        )
    }

    private suspend fun write(plan: suspend (Store.Transaction) -> RecordChange): RecordChange {
        val change = gateway.store.transaction { tx ->
            requireLive(tx)
            when (mode) {
                SessionMode.Touch -> plan(tx).also { gateway.saveFromTouch(tx, app, it) }
                SessionMode.AssistantRead ->
                    refuse(RefusalCode.TOOL_READ_ONLY, "This tool may only read, so it can't save anything.")
                is SessionMode.AssistantChange -> {
                    if (!tx.access(app.appId).change) throw assistantChangeOff(app.name)
                    if (mode.staged.size >= MAX_STAGED) {
                        refuse(RefusalCode.LIMIT_REACHED, "One tool call can change at most $MAX_STAGED items.")
                    }
                    val planned = plan(tx)
                    if (mode.staged.any { it.recordId == planned.recordId }) {
                        refuse(RefusalCode.INVALID_INPUT, "One tool call can change each item only once.")
                    }
                    mode.staged += planned
                    planned
                }
            }
        }
        if (mode == SessionMode.Touch) gateway.changed()
        return change
    }

    private suspend fun requireRead(tx: Store.Transaction) {
        requireLive(tx)
        if (mode != SessionMode.Touch && !tx.access(app.appId).read) throw assistantReadOff(app.name)
    }

    private suspend fun requireLive(tx: Store.Transaction) {
        if (closed) refuse(RefusalCode.SESSION_CLOSED, "${app.name} was closed.")
        tx.requireRevision(app.appId, app.revision)
        if (manifest.access.none { it.capability == Manifest.RECORDS }) {
            refuse(RefusalCode.APP_ACCESS_MISSING, "${app.name} did not ask to save data.")
        }
    }

    private suspend fun Store.Transaction.requireRecord(id: String, expectedVersion: Long? = null): Record {
        val record = record(app.appId, id)
            ?: refuse(RefusalCode.RECORD_NOT_FOUND, "This item no longer exists.")
        if (expectedVersion != null && record.version != expectedVersion) {
            refuse(RefusalCode.RECORD_CHANGED, "This item has changed since it was opened.")
        }
        return record
    }

    private fun requireType(type: String): DataType = manifest.dataType(type)
        ?: refuse(RefusalCode.INVALID_INPUT, "${app.name} has no data type called $type.")

    private fun checkData(type: String, data: JsonObject): DataType {
        val dataType = requireType(type)
        if (data.toString().length > MAX_RECORD_CHARS) {
            refuse(RefusalCode.LIMIT_REACHED, "This ${dataType.title} is too large to save.")
        }
        firstProblem(dataType.schema, data)?.let {
            refuse(RefusalCode.INVALID_INPUT, "This ${dataType.title} is not valid. $it")
        }
        return dataType
    }

    private fun Record.snapshot() = Snapshot(version, createdAt, data)

    companion object {
        internal const val MAX_LIST = 200
        internal const val MAX_STAGED = 20
        internal const val MAX_RECORD_CHARS = 64 * 1024
    }
}
