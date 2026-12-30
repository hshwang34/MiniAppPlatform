package dev.miniapp.platform.data

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import dev.miniapp.core.Actor
import dev.miniapp.core.AppFacts
import dev.miniapp.core.AppNotification
import dev.miniapp.core.Arrival
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.CachedAnswer
import dev.miniapp.core.ChangeLabel
import dev.miniapp.core.Grant
import dev.miniapp.core.GrantState
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.LoggedRequest
import dev.miniapp.core.Outcome
import dev.miniapp.core.ReadStore
import dev.miniapp.core.ReadTransaction
import dev.miniapp.core.Receipt
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.Record
import dev.miniapp.core.RecordPosition
import dev.miniapp.core.Repeat
import dev.miniapp.core.Sending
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

    override suspend fun grant(appId: String, block: String) = dao.grant(appId, block)?.toGrant()
    override suspend fun grants(appId: String) = dao.grants(appId).map { it.toGrant() }
    override suspend fun facts(appId: String) = dao.facts(appId)?.toFacts() ?: AppFacts()
    override suspend fun cached(appId: String, key: String) = dao.cached(appId, key)?.let {
        CachedAnswer(it.appId, it.block, it.key, Json.parseToJsonElement(it.data), it.fetchedAt)
    }
    override suspend fun requestLog(appId: String) = dao.requestLog(appId).map {
        // A result that a newer version wrote reads as a failure, which claims the least.
        val outcome = Outcome.entries.find { known -> known.name == it.outcome } ?: Outcome.FAILED
        LoggedRequest(it.id, it.appId, it.at, it.what, it.sent, outcome, it.times, it.lastAt)
    }
    override suspend fun requestTimes(appId: String, what: String, since: Long) = dao.requestTimes(appId, what, since)
    override suspend fun notifications(appId: String?) = dao.notifications(appId).map {
        AppNotification(
            it.appId,
            it.id,
            it.text,
            it.at,
            Repeat.entries.find { known -> known.name == it.repeat } ?: Repeat.NONE,
            it.nextAt,
        )
    }
    override suspend fun carried() = dao.carried()?.let { Json.decodeFromString<Set<String>>(it) } ?: emptySet()

    // Anything unknown reads as the careful side: off, and someone else's app.
    private fun GrantRow.toGrant() = Grant(
        appId, block, if (state == GrantState.ALLOWED.name) GrantState.ALLOWED else GrantState.OFF,
        Json.decodeFromString(operations), Json.decodeFromString(asked), choice, consent, decidedAt, kept,
        Json.decodeFromString(decided),
    )

    private fun FactsRow.toFacts() = AppFacts(
        Arrival.entries.find { it.name == arrival } ?: Arrival.FILE, opened,
        Json.decodeFromString<Set<String>>(privateKinds) - HELD_OUTSIDE_TEXT,
        when (sending) {
            null -> null
            Sending.BOTH.name -> Sending.BOTH
            else -> Sending.APART
        },
        Json.decodeFromString(sendingKinds), Json.decodeFromString(sendingAddresses), notificationsOn, shownDay,
        shownCount,
        heldOutsideText = HELD_OUTSIDE_TEXT in Json.decodeFromString<Set<String>>(privateKinds),
    )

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
        dao.deleteNotifications(appId)
        dao.deleteRequestTimes(appId)
        dao.deleteLog(appId)
        dao.deleteCached(appId)
        dao.deleteFacts(appId)
        dao.deleteGrants(appId)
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
            record.appId,
            record.id,
            record.type,
            record.version,
            record.data.toString(),
            record.createdAt,
            record.updatedAt,
            record.sizeBytes,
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

    override suspend fun putGrant(grant: Grant) = dao.putGrant(
        GrantRow(
            grant.appId, grant.block, grant.state.name, Json.encodeToString(grant.operations),
            Json.encodeToString(grant.asked), grant.choice, grant.consent, grant.decidedAt, grant.kept,
            Json.encodeToString(grant.decided),
        ),
    )

    override suspend fun deleteGrant(appId: String, block: String) = dao.deleteGrant(appId, block)

    override suspend fun putFacts(appId: String, facts: AppFacts) = dao.putFacts(
        FactsRow(
            appId, facts.arrival.name, facts.opened,
            Json.encodeToString(
                if (facts.heldOutsideText) facts.privateKinds + HELD_OUTSIDE_TEXT else facts.privateKinds,
            ),
            facts.sending?.name,
            Json.encodeToString(facts.sendingKinds), Json.encodeToString(facts.sendingAddresses), facts.notificationsOn,
            facts.shownDay, facts.shownCount,
        ),
    )

    override suspend fun putCached(answer: CachedAnswer) {
        dao.deleteCachedKey(answer.appId, answer.key)
        dao.addCached(CachedRow(0, answer.appId, answer.block, answer.key, answer.data.toString(), answer.fetchedAt))
        dao.keepNewestCached(answer.appId, CachedAnswer.MAX_KEPT)
    }

    override suspend fun deleteCached(appId: String, block: String) = dao.deleteCachedOf(appId, block)

    override suspend fun putLogLine(line: LoggedRequest) {
        val changed = dao.changeLogLine(
            line.appId,
            line.id,
            line.at,
            line.what,
            line.sent,
            line.outcome.name,
            line.times,
            line.lastAt,
        )
        if (changed == 0) {
            dao.addLogLine(
                LogRow(
                    0, line.id, line.appId, line.at, line.what, line.sent,
                    line.outcome.name, line.times, line.lastAt,
                ),
            )
        }
        // Own addresses and everything else each keep their own newest lines, so neither pushes the other out.
        for (isWeb in listOf(true, false)) dao.keepNewestLogLines(line.appId, Grant.WEB, isWeb, LoggedRequest.MAX_KEPT)
    }

    override suspend fun deleteLogLine(appId: String, id: String) = dao.deleteLogLine(appId, id)

    override suspend fun setCarried(kinds: Set<String>) = dao.putCarried(CarriedRow(0, Json.encodeToString(kinds)))

    override suspend fun addRequestTime(appId: String, what: String, at: Long) {
        // Nothing asks for a time that is older than a day, so the table stays as small as the limits.
        dao.deleteRequestTimesBefore(appId, what, at - KEPT_TIMES_MILLIS)
        dao.addRequestTime(RequestTimeRow(0, appId, what, at))
    }

    override suspend fun removeRequestTime(appId: String, what: String, at: Long) =
        dao.removeRequestTime(appId, what, at)

    override suspend fun putNotification(notification: AppNotification) = dao.putNotification(
        NotificationRow(
            notification.appId,
            notification.id,
            notification.text,
            notification.at,
            notification.repeat.name,
            notification.nextAt,
        ),
    )

    override suspend fun deleteNotification(appId: String, id: String) = dao.deleteNotification(appId, id)

    private companion object {
        /** Two days, so that a clock that was set back a day loses nothing that still counts. */
        const val KEPT_TIMES_MILLIS = 2 * 24 * 60 * 60 * 1000L
    }
}
