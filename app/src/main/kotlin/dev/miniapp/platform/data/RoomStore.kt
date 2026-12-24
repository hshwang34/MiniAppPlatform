package dev.miniapp.platform.data

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import dev.miniapp.core.Actor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.ChangeLabel
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.ReadStore
import dev.miniapp.core.ReadTransaction
import dev.miniapp.core.Receipt
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.Record
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.Store
import dev.miniapp.core.Tile
import dev.miniapp.core.TileSize
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.Transaction
import dev.miniapp.core.UndoneBy
import dev.miniapp.core.Usage
import dev.miniapp.core.UsedTool
import javax.inject.Inject
import kotlinx.serialization.json.Json

class RoomStore @Inject constructor(private val database: PlatformDatabase) : Store {
    override val readOnly: ReadStore = RoomReadStore(database)

    override suspend fun <T> read(block: suspend (ReadTransaction) -> T): T = readOnly.read(block)

    override suspend fun <T> transaction(block: suspend (Transaction) -> T): T {
        val transaction = RoomTransaction(database.dao())
        return database.useWriterConnection {
            // Room's default can lose the last saves if the phone loses power. "Saved" has to mean saved.
            it.executeSQL("PRAGMA synchronous = FULL")
            database.withWriteTransaction { block(transaction) }
        }
    }
}

/** Room's read transactions cannot write, and this class offers no way to start any other kind. */
private class RoomReadStore(private val database: PlatformDatabase) : ReadStore {
    override suspend fun <T> read(block: suspend (ReadTransaction) -> T): T {
        val transaction = RoomReadTransaction(database.dao())
        return database.withReadTransaction { block(transaction) }
    }
}

private open class RoomReadTransaction(private val dao: PlatformDao) : ReadTransaction {
    override suspend fun app(appId: String) = dao.app(appId)?.toApp()
    override suspend fun appByPackage(packageId: String) = dao.appByPackage(packageId)?.toApp()
    override suspend fun apps() = dao.apps().map { it.toApp() }
    override suspend fun access(appId: String) =
        dao.access(appId)?.let { AssistantAccess(it.assistantRead, it.assistantChange) } ?: AssistantAccess()
    override suspend fun changesTurnedOff() = dao.changesTurnedOff()

    // An unknown size must not break the homepage and every install.
    override suspend fun tiles() = dao.tiles().map { row ->
        Tile(row.appId, TileSize.entries.find { it.name == row.size } ?: TileSize.SMALL)
    }

    override suspend fun record(appId: String, id: String) = dao.record(appId, id)?.toRecord()
    override suspend fun records(appId: String, type: String, limit: Int, after: RecordPosition) =
        dao.records(appId, type, limit, after.createdAt, after.id).map { it.toRecord() }
    override suspend fun recordStamp(appId: String) = dao.recordStamp(appId)
    override suspend fun recordUsage(appId: String) = dao.recordUsage(appId).toUsage()

    override suspend fun receipt(changeId: String) = dao.receipt(changeId)?.toReceipt()
    override suspend fun receiptSummaries(appId: String?, limit: Int) =
        dao.receiptSummaries(appId, limit).map { it.toSummary() }
    override suspend fun receiptsOf(requestId: String) = dao.receiptsOf(requestId).map { it.toReceipt() }
    override suspend fun receiptsNotUndone(appId: String) = dao.receiptsNotUndone(appId).map { it.toReceipt() }
    override suspend fun lastRequested() = dao.lastRequested()?.toReceipt()
    override suspend fun undoneSince(by: UndoneBy, since: Long) = dao.undoneSince(by.name, since)
    override suspend fun requestedKindsSince(since: Long) = dao.requestedLabelsSince(since)
        .flatMap { Json.decodeFromString<List<ChangeLabel>>(it) }.map { it.kind }
    override suspend fun requestedSince(since: Long) = dao.requestedSince(since).toUsage()
    override suspend fun receiptUsage(appId: String) = dao.receiptUsage(appId).toUsage()

    private fun AppRow.toApp() = InstalledApp(
        appId, packageId, name, version, versionCode, revision, signerId, manifestText, installedAt,
    )

    private fun RecordRow.toRecord() =
        Record(appId, id, type, version, Json.decodeFromString(data), createdAt, updatedAt)

    private fun ReceiptRow.toReceipt() = Receipt(
        changeId, appId, appName, Actor.valueOf(actor), usedTool(toolLabel, toolProvider),
        Json.decodeFromString(changes), savedAt, undoneAt, requestId, incomplete,
        beforeRemoved = undoneAt == null && undoneBy == BEFORE_REMOVED,
    )

    private fun ReceiptSummaryRow.toSummary() = ReceiptSummary(
        changeId, appId, appName, Actor.valueOf(actor), usedTool(toolLabel, toolProvider),
        Json.decodeFromString(labels), savedAt, undoneAt, requestId,
    )

    private fun usedTool(label: String?, provider: String?) =
        label?.let { UsedTool(it, provider?.let(ToolProvider::valueOf)) }

    private fun UsageRow.toUsage() = Usage(count, bytes)
}

private class RoomTransaction(private val dao: PlatformDao) : RoomReadTransaction(dao), Transaction {
    override suspend fun putApp(app: InstalledApp) = dao.putApp(
        AppRow(
            app.appId, app.packageId, app.name, app.version, app.versionCode, app.revision,
            app.signerId, app.manifestText, app.installedAt,
        ),
    )

    // The foreign keys would do the same. Named here, so that what a person deletes never depends on a setting.
    override suspend fun deleteApp(appId: String) {
        dao.markBeforeRemoved(appId)
        dao.deleteReceipts(appId)
        dao.deleteRecords(appId)
        dao.deleteTile(appId)
        dao.deleteAccess(appId)
        dao.deleteApp(appId)
    }

    override suspend fun setAccess(appId: String, access: AssistantAccess, decided: Boolean) = dao.putAccess(
        AccessRow(appId, access.read, access.change, askAgain = !decided && dao.access(appId)?.askAgain == true),
    )

    override suspend fun setTiles(tiles: List<Tile>) {
        dao.deleteTiles()
        dao.addTiles(tiles.mapIndexed { position, tile -> TileRow(tile.appId, position, tile.size.name) })
    }

    override suspend fun putRecord(record: Record) = dao.putRecord(
        RecordRow(
            record.appId, record.id, record.type, record.version, record.data.toString(),
            record.createdAt, record.updatedAt, record.sizeBytes,
        ),
    )

    override suspend fun deleteRecord(appId: String, id: String) = dao.deleteRecord(appId, id)

    override suspend fun addReceipt(receipt: Receipt) = dao.addReceipt(
        ReceiptRow(
            changeId = receipt.changeId,
            appId = receipt.appId,
            appName = receipt.appName,
            actor = receipt.actor.name,
            toolLabel = receipt.tool?.label,
            toolProvider = receipt.tool?.provider?.name,
            changes = Json.encodeToString(receipt.changes),
            labels = Json.encodeToString(receipt.summary.changes),
            savedAt = receipt.savedAt,
            undoneAt = receipt.undoneAt,
            sizeBytes = receipt.sizeBytes,
            requestId = receipt.requestId,
            incomplete = receipt.incomplete,
        ),
    )

    override suspend fun putChanges(receipt: Receipt) =
        dao.putChanges(receipt.changeId, Json.encodeToString(receipt.changes), receipt.sizeBytes)

    override suspend fun deleteOldestReceipt(appId: String) {
        dao.markOldestRequestIncomplete(appId)
        dao.deleteOldestReceipt(appId)
    }

    override suspend fun markUndone(changeId: String, undoneAt: Long, by: UndoneBy?) =
        dao.markUndone(changeId, undoneAt, by?.name)
}
