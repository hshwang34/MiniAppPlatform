package dev.miniapp.platform.data

import androidx.room3.AutoMigration
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.room3.Upsert

@Entity(tableName = "apps", indices = [Index("packageId", unique = true)])
data class AppRow(
    @PrimaryKey val appId: String,
    val packageId: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val revision: String,
    val signerId: String,
    val manifestText: String,
    val installedAt: Long,
)

@Entity(
    tableName = "access",
    foreignKeys = [ForeignKey(AppRow::class, ["appId"], ["appId"], onDelete = ForeignKey.CASCADE)],
)
data class AccessRow(
    @PrimaryKey val appId: String,
    val assistantRead: Boolean,
    val assistantChange: Boolean,
    /** Since version 4. The upgrade turned changes off here, and the person has not decided since. */
    @ColumnInfo(defaultValue = "0") val askAgain: Boolean = false,
)

@Entity(
    tableName = "tiles",
    foreignKeys = [ForeignKey(AppRow::class, ["appId"], ["appId"], onDelete = ForeignKey.CASCADE)],
)
data class TileRow(@PrimaryKey val appId: String, val position: Int, val size: String)

@Entity(
    tableName = "records",
    primaryKeys = ["appId", "id"],
    foreignKeys = [ForeignKey(AppRow::class, ["appId"], ["appId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("appId", "type", "createdAt"), Index("appId", "sizeBytes")],
)
data class RecordRow(
    val appId: String,
    val id: String,
    val type: String,
    val version: Long,
    val data: String,
    val createdAt: Long,
    val updatedAt: Long,
    val sizeBytes: Int,
)

@Entity(
    tableName = "receipts",
    foreignKeys = [ForeignKey(AppRow::class, ["appId"], ["appId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("changeId", unique = true), Index("appId", "sizeBytes"), Index("requestId", "savedAt")],
)
data class ReceiptRow(
    /** Order of saving, which clock changes can't disturb. */
    @PrimaryKey(autoGenerate = true) val position: Long = 0,
    val changeId: String,
    val appId: String,
    val appName: String,
    val actor: String,
    val toolLabel: String?,
    /** Null for changes saved before version 2, and for changes made in the app itself. */
    val toolProvider: String?,
    val changes: String,
    val labels: String,
    val savedAt: Long,
    val undoneAt: Long?,
    val sizeBytes: Int,
    /** Since version 4. Null for changes that no request to the assistant saved by itself. */
    val requestId: String? = null,
    /** Since version 4. */
    @ColumnInfo(defaultValue = "0") val incomplete: Boolean = false,
    /**
     * Since version 4. Null if it was undone in the platform itself, or not at all. While [undoneAt] is null it can be
     * [BEFORE_REMOVED].
     */
    val undoneBy: String? = null,
)

/** In [ReceiptRow.undoneBy], where an undo writes over it. A column of its own would need another version. */
internal const val BEFORE_REMOVED = "BEFORE_REMOVED"

/** A [ReceiptRow] without the saved contents. */
data class ReceiptSummaryRow(
    val changeId: String,
    val appId: String,
    val appName: String,
    val actor: String,
    val toolLabel: String?,
    val toolProvider: String?,
    val labels: String,
    val savedAt: Long,
    val undoneAt: Long?,
    val requestId: String?,
)

data class UsageRow(val count: Int, val bytes: Long)

@Dao
interface PlatformDao {
    @Query("SELECT * FROM apps WHERE appId = :appId")
    suspend fun app(appId: String): AppRow?

    @Query("SELECT * FROM apps WHERE packageId = :packageId")
    suspend fun appByPackage(packageId: String): AppRow?

    @Query("SELECT * FROM apps ORDER BY name, appId")
    suspend fun apps(): List<AppRow>

    // An upsert, because replacing the row would delete the app's records.
    @Upsert
    suspend fun putApp(app: AppRow)

    @Query("DELETE FROM apps WHERE appId = :appId")
    suspend fun deleteApp(appId: String)

    @Query("DELETE FROM access WHERE appId = :appId")
    suspend fun deleteAccess(appId: String)

    @Query("DELETE FROM tiles WHERE appId = :appId")
    suspend fun deleteTile(appId: String)

    @Query("DELETE FROM records WHERE appId = :appId")
    suspend fun deleteRecords(appId: String)

    /** Just before the receipts of [appId] are deleted. Does nothing if it has no request that could be undone. */
    @Query(
        "UPDATE receipts SET undoneBy = '$BEFORE_REMOVED' WHERE requestId IS NOT NULL AND undoneAt IS NULL AND EXISTS (" +
            "SELECT 1 FROM (SELECT position, requestId FROM receipts WHERE appId = :appId AND requestId IS NOT NULL " +
            "AND undoneAt IS NULL ORDER BY position DESC LIMIT 1) AS newest " +
            "WHERE receipts.position < newest.position AND receipts.requestId != newest.requestId)",
    )
    suspend fun markBeforeRemoved(appId: String)

    @Query("DELETE FROM receipts WHERE appId = :appId")
    suspend fun deleteReceipts(appId: String)

    @Query("SELECT * FROM access WHERE appId = :appId")
    suspend fun access(appId: String): AccessRow?

    @Query("SELECT appId FROM access WHERE askAgain ORDER BY appId")
    suspend fun changesTurnedOff(): List<String>

    @Upsert
    suspend fun putAccess(access: AccessRow)

    @Query("SELECT * FROM tiles ORDER BY position")
    suspend fun tiles(): List<TileRow>

    @Query("DELETE FROM tiles")
    suspend fun deleteTiles()

    @Insert
    suspend fun addTiles(tiles: List<TileRow>)

    @Query("SELECT * FROM records WHERE appId = :appId AND id = :id")
    suspend fun record(appId: String, id: String): RecordRow?

    @Query(
        "SELECT * FROM records WHERE appId = :appId AND type = :type " +
            "AND createdAt <= :createdAt AND (createdAt < :createdAt OR id < :id) " +
            "ORDER BY createdAt DESC, id DESC LIMIT :limit",
    )
    suspend fun records(appId: String, type: String, limit: Int, createdAt: Long, id: String): List<RecordRow>

    // Every save adds a receipt and every undo marks one, so together these change with the data.
    @Query(
        "SELECT COALESCE((SELECT changeId FROM receipts WHERE appId = :appId ORDER BY position DESC LIMIT 1), '') " +
            "|| ':' || COUNT(undoneAt) FROM receipts WHERE appId = :appId",
    )
    suspend fun recordStamp(appId: String): String

    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(sizeBytes), 0) AS bytes FROM records WHERE appId = :appId")
    suspend fun recordUsage(appId: String): UsageRow

    @Upsert
    suspend fun putRecord(record: RecordRow)

    @Query("DELETE FROM records WHERE appId = :appId AND id = :id")
    suspend fun deleteRecord(appId: String, id: String)

    @Query("SELECT * FROM receipts WHERE changeId = :changeId")
    suspend fun receipt(changeId: String): ReceiptRow?

    @Query(
        "SELECT changeId, appId, appName, actor, toolLabel, toolProvider, labels, savedAt, undoneAt, " +
            "requestId FROM receipts WHERE :appId IS NULL OR appId = :appId ORDER BY position DESC LIMIT :limit",
    )
    suspend fun receiptSummaries(appId: String?, limit: Int): List<ReceiptSummaryRow>

    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(sizeBytes), 0) AS bytes FROM receipts WHERE appId = :appId")
    suspend fun receiptUsage(appId: String): UsageRow

    @Query("SELECT * FROM receipts WHERE requestId = :requestId ORDER BY position")
    suspend fun receiptsOf(requestId: String): List<ReceiptRow>

    @Query("SELECT * FROM receipts WHERE appId = :appId AND undoneAt IS NULL ORDER BY position")
    suspend fun receiptsNotUndone(appId: String): List<ReceiptRow>

    @Query("UPDATE receipts SET changes = :changes, sizeBytes = :sizeBytes WHERE changeId = :changeId")
    suspend fun putChanges(changeId: String, changes: String, sizeBytes: Int)

    @Query("SELECT * FROM receipts WHERE requestId IS NOT NULL AND undoneAt IS NULL ORDER BY position DESC LIMIT 1")
    suspend fun lastRequested(): ReceiptRow?

    @Query(
        "SELECT COUNT(*) AS count, COALESCE(SUM(sizeBytes), 0) AS bytes FROM receipts " +
            "WHERE requestId IS NOT NULL AND savedAt >= :since",
    )
    suspend fun requestedSince(since: Long): UsageRow

    // A plain insert, so saving one change twice fails even if every other check were wrong.
    @Insert
    suspend fun addReceipt(receipt: ReceiptRow)

    /** For the oldest receipt of [appId], just before it is deleted. */
    @Query(
        "UPDATE receipts SET incomplete = 1 WHERE requestId = (SELECT requestId FROM receipts " +
            "WHERE position = (SELECT MIN(position) FROM receipts WHERE appId = :appId) AND undoneAt IS NULL)",
    )
    suspend fun markOldestRequestIncomplete(appId: String)

    @Query("DELETE FROM receipts WHERE position = (SELECT MIN(position) FROM receipts WHERE appId = :appId)")
    suspend fun deleteOldestReceipt(appId: String)

    @Query("UPDATE receipts SET undoneAt = :undoneAt, undoneBy = :by WHERE changeId = :changeId")
    suspend fun markUndone(changeId: String, undoneAt: Long, by: String?)

    @Query("SELECT COUNT(DISTINCT requestId) FROM receipts WHERE undoneBy = :by AND undoneAt >= :since")
    suspend fun undoneSince(by: String, since: Long): Int

    @Query("SELECT labels FROM receipts WHERE requestId IS NOT NULL AND savedAt >= :since")
    suspend fun requestedLabelsSince(since: Long): List<String>
}

/**
 * Until version 3, change access meant that the person approved every change. From version 4 on changes are saved
 * at once, which nobody has agreed to yet. So it is off until the person turns it on again.
 */
class AskAgainForChanges : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) =
        connection.execSQL("UPDATE access SET askAgain = assistantChange, assistantChange = 0")
}

@Database(
    entities = [AppRow::class, AccessRow::class, TileRow::class, RecordRow::class, ReceiptRow::class],
    version = 4,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = AskAgainForChanges::class),
    ],
)
abstract class PlatformDatabase : RoomDatabase() {
    abstract fun dao(): PlatformDao
}
