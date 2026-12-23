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
)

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

/** Proof that a change was saved, holding everything needed to undo it. */
data class Receipt(
    val changeId: String,
    val appId: String,
    val appName: String,
    val actor: Actor,
    val toolLabel: String?,
    val changes: List<RecordChange>,
    val savedAt: Long,
    val undoneAt: Long? = null,
)

interface Store {
    /** Runs [block] alone: no other transaction overlaps it, and an exception undoes all its writes. */
    suspend fun <T> transaction(block: suspend (Transaction) -> T): T

    interface Transaction {
        suspend fun app(appId: String): InstalledApp?
        suspend fun appByPackage(packageId: String): InstalledApp?
        suspend fun apps(): List<InstalledApp>
        suspend fun putApp(app: InstalledApp)

        suspend fun access(appId: String): AssistantAccess
        suspend fun setAccess(appId: String, access: AssistantAccess)

        suspend fun record(appId: String, id: String): Record?
        /** Newest first. */
        suspend fun records(appId: String, type: String, limit: Int): List<Record>
        suspend fun countRecords(appId: String): Int
        suspend fun putRecord(record: Record)
        suspend fun deleteRecord(appId: String, id: String)

        suspend fun receipt(changeId: String): Receipt?
        /** Newest first. */
        suspend fun receipts(limit: Int): List<Receipt>
        suspend fun addReceipt(receipt: Receipt)
        suspend fun markUndone(changeId: String, undoneAt: Long)
    }
}

/** Where installed web files live. */
interface AppFiles {
    suspend fun write(appId: String, revision: String, files: Map<String, ByteArray>)

    suspend fun deleteOtherRevisions(appId: String, keep: String)
}

interface Clock {
    /** Shown to people. The person can change it. */
    fun wallMillis(): Long

    /** Used for expiry. It only moves forward. */
    fun monotonicMillis(): Long
}
