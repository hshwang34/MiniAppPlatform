package dev.miniapp.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

data class InstalledApp(
    /** Random and chosen by the platform. A package cannot influence it. */
    val appId: String,
    val packageId: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val revision: String,
    val signerId: String,
    val manifestText: String,
    val installedAt: Long,
)

/** What the person lets the assistant do with one app. */
data class AssistantAccess(val read: Boolean = false, val change: Boolean = false)

data class Record(
    val appId: String,
    val id: String,
    val type: String,
    val version: Long,
    val data: JsonObject,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val sizeBytes: Int get() = data.sizeBytes()
}

internal fun JsonObject.sizeBytes() = toString().encodeToByteArray().size

enum class ChangeKind { CREATE, UPDATE, DELETE }

/** One record change. [before] is null for a create and [after] is null for a delete. */
@Serializable
data class RecordChange(
    val kind: ChangeKind,
    val recordId: String,
    val type: String,
    val typeTitle: String,
    val before: Snapshot? = null,
    val after: Snapshot? = null,
)

@Serializable
data class Snapshot(val version: Long, val createdAt: Long, val data: JsonObject)

enum class Actor { TOUCH, ASSISTANT }

/**
 * The tool behind a change.
 *
 * @property provider null in receipts from before this was recorded.
 */
data class UsedTool(val label: String, val provider: ToolProvider?)

/** Proof that a change was saved, holding everything needed to undo it. */
data class Receipt(
    val changeId: String,
    val appId: String,
    val appName: String,
    val actor: Actor,
    /** Null for a change made in the app itself. */
    val tool: UsedTool?,
    val changes: List<RecordChange>,
    val savedAt: Long,
    val undoneAt: Long? = null,
    /**
     * The same for every change that one request to the assistant saved, in any app. They are undone together.
     * Null for a change made in the app itself, and for one that the person approved by hand.
     */
    val requestId: String? = null,
    /** Another change of the same request is no longer in the history, so the request can't be undone. */
    val incomplete: Boolean = false,
    /** An app that was removed since had a newer request. So this one is not what "the last change" means. */
    val beforeRemoved: Boolean = false,
) {
    val sizeBytes: Int get() = json.encodeToString(changes).encodeToByteArray().size

    val summary: ReceiptSummary
        get() = ReceiptSummary(
            changeId, appId, appName, actor, tool,
            changes.map { ChangeLabel(it.kind, it.typeTitle) }, savedAt, undoneAt, requestId,
        )
}

@Serializable
data class ChangeLabel(val kind: ChangeKind, val typeTitle: String)

/** A receipt without the saved contents, for showing in a list. */
data class ReceiptSummary(
    val changeId: String,
    val appId: String,
    val appName: String,
    val actor: Actor,
    /** Null for a change made in the app itself. */
    val tool: UsedTool?,
    val changes: List<ChangeLabel>,
    val savedAt: Long,
    val undoneAt: Long?,
    val requestId: String? = null,
)

/** The ways to undo that go through the assistant's app. Each has its own limit. */
enum class UndoneBy {
    /** The assistant was asked to. */
    ASSISTANT,

    /** The button in the assistant's own notice. The platform can't tell a tap there from code in that app. */
    NOTICE,
}

data class Usage(val count: Int, val bytes: Long)

/** What can be seen inside one consistent view of the data. */
interface ReadTransaction {
    suspend fun app(appId: String): InstalledApp?
    suspend fun appByPackage(packageId: String): InstalledApp?
    suspend fun apps(): List<InstalledApp>
    suspend fun access(appId: String): AssistantAccess
    /** Apps where an upgrade of the platform turned changes off, until the person decides about changes. */
    suspend fun changesTurnedOff(): List<String>
    /** The saved tiles in order. An app from before the board existed has none until the next install. */
    suspend fun tiles(): List<Tile>
    suspend fun record(appId: String, id: String): Record?
    /** Those after [after], newest first. Records made in the same millisecond are sorted by id. */
    suspend fun records(
        appId: String,
        type: String,
        limit: Int,
        after: RecordPosition = RecordPosition.START,
    ): List<Record>
    /** The size of an app's records, as the sum of [Record.sizeBytes]. */
    suspend fun recordUsage(appId: String): Usage
    suspend fun receipt(changeId: String): Receipt?
    /** Newest first, for one app or for all when [appId] is null. */
    suspend fun receiptSummaries(appId: String?, limit: Int): List<ReceiptSummary>
    /** Everything one request saved, in the order of saving. */
    suspend fun receiptsOf(requestId: String): List<Receipt>
    /** Every change in one app that is not undone, in the order of saving. */
    suspend fun receiptsNotUndone(appId: String): List<Receipt>
    /** The newest change that a request saved and that is not undone. */
    suspend fun lastRequested(): Receipt?
    /** The size of what requests saved since [since], undone or not, in every app. */
    suspend fun requestedSince(since: Long): Usage
    /** What the same requests did, one entry for each item. */
    suspend fun requestedKindsSince(since: Long): List<ChangeKind>
    /** How many requests were undone through [by] since [since]. */
    suspend fun undoneSince(by: UndoneBy, since: Long): Int
    /** Differs after every save and undo in this app. */
    suspend fun recordStamp(appId: String): String
    /** The size of an app's receipts, as the sum of [Receipt.sizeBytes]. */
    suspend fun receiptUsage(appId: String): Usage
    /** What the person decided about one block for one app. Null when nobody was asked. An own address is the block `web`. */
    suspend fun grant(appId: String, block: String): Grant?
    suspend fun grants(appId: String): List<Grant>
    /** What else is kept about an app. One that has nothing saved yet gets what a new [AppFacts] holds. */
    suspend fun facts(appId: String): AppFacts
    suspend fun cached(appId: String, key: String): CachedAnswer?
    /** The app's last calls, newest first. */
    suspend fun requestLog(appId: String): List<LoggedRequest>
    /** When the app really asked for [what], at [since] or later, oldest first. */
    suspend fun requestTimes(appId: String, what: String, since: Long): List<Long>
    /** By [AppNotification.nextAt], then by id. Those of every app when [appId] is null. */
    suspend fun notifications(appId: String?): List<AppNotification>
    /**
     * The private data that an assistant has read in the conversation that is going on, as the kinds of the mark.
     * It belongs to no app, and it must outlive the process: a restart does not make the assistant forget.
     */
    suspend fun carried(): Set<String>
}

internal suspend fun ReadTransaction.requireApp(appId: String): InstalledApp =
    app(appId) ?: refuse(RefusalCode.APP_NOT_FOUND, "This mini-app is not installed.")

internal suspend fun ReadTransaction.requireRevision(appId: String, revision: String): InstalledApp {
    val app = requireApp(appId)
    if (app.revision != revision) {
        refuse(RefusalCode.APP_UPDATED, "${app.name} was updated. Open it again and retry.")
    }
    return app
}

interface Transaction : ReadTransaction {
    suspend fun putApp(app: InstalledApp)
    /**
     * Also deletes everything that belongs to the app: its access, tile, records and receipts, and its grants, facts,
     * kept answers, request log, request times and notifications. Requests that are older than the newest one in this
     * app that is not undone get [Receipt.beforeRemoved].
     */
    suspend fun deleteApp(appId: String)
    /** @param decided whether the person decided about changes. If not, [changesTurnedOff] stays as it is. */
    suspend fun setAccess(appId: String, access: AssistantAccess, decided: Boolean = true)
    /** Replaces the whole board. */
    suspend fun setTiles(tiles: List<Tile>)
    suspend fun putRecord(record: Record)
    suspend fun deleteRecord(appId: String, id: String)
    suspend fun addReceipt(receipt: Receipt)
    /** Replaces only [Receipt.changes]. */
    suspend fun putChanges(receipt: Receipt)
    /** Also marks what the same request saved elsewhere as [Receipt.incomplete], unless this one was undone. */
    suspend fun deleteOldestReceipt(appId: String)
    suspend fun markUndone(changeId: String, undoneAt: Long, by: UndoneBy? = null)
    /** Replaces the grant of the same app and block. */
    suspend fun putGrant(grant: Grant)
    suspend fun deleteGrant(appId: String, block: String)
    suspend fun putFacts(appId: String, facts: AppFacts)
    /** Replaces the answer with the same key. Keeps the newest [CachedAnswer.MAX_KEPT] of the app. */
    suspend fun putCached(answer: CachedAnswer)
    /** Deletes what the app kept from one block. */
    suspend fun deleteCached(appId: String, block: String)
    /**
     * Adds a line, or replaces the one with the same id. Keeps the app's newest [LoggedRequest.MAX_KEPT] lines for its
     * own addresses, and beside them its newest [LoggedRequest.MAX_KEPT] other lines, so that neither pushes the
     * other out.
     */
    suspend fun putLogLine(line: LoggedRequest)
    suspend fun deleteLogLine(appId: String, id: String)
    suspend fun setCarried(kinds: Set<String>)
    /** Times older than a day are never asked for again, so they may be deleted here. */
    suspend fun addRequestTime(appId: String, what: String, at: Long)
    /** Takes one time back, for a request that turned out not to be made. */
    suspend fun removeRequestTime(appId: String, what: String, at: Long)
    /** Replaces the notification with the same app and id. */
    suspend fun putNotification(notification: AppNotification)
    suspend fun deleteNotification(appId: String, id: String)
}

/** Data access without any way to write. */
interface ReadStore {
    suspend fun <T> read(block: suspend (ReadTransaction) -> T): T
}

interface Store : ReadStore {
    /** Runs [block] alone: no other write overlaps it, and an exception undoes all its writes. */
    suspend fun <T> transaction(block: suspend (Transaction) -> T): T

    /** The same data as a separate object, so holding it never gives access to [transaction]. */
    val readOnly: ReadStore
}

/** Where installed web files live. */
interface AppFiles {
    suspend fun write(appId: String, revision: String, files: Map<String, ByteArray>)

    suspend fun deleteOtherRevisions(appId: String, keep: String)

    /** Deletes the files of every other app. */
    suspend fun keepOnly(appIds: Set<String>)
}

interface Clock {
    /** Shown to people. The person can change it. */
    fun wallMillis(): Long

    /** Used for expiry. It only moves forward. */
    fun monotonicMillis(): Long
}
