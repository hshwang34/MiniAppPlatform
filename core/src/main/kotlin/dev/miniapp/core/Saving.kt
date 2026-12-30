package dev.miniapp.core

import java.util.concurrent.CopyOnWriteArrayList

/** Writes changes to records together with their receipt, and keeps the limits on room and on speed. */
internal class Saving(private val clock: Clock) {
    /**
     * When the assistant tried to save an item that exists already. These count like saved changes. Otherwise an
     * assistant without read access could try out what is saved, without limit. Only used inside a store transaction.
     */
    private val duplicates = CopyOnWriteArrayList<Long>()

    /** @param requestId only for what the assistant saves without anyone looking. */
    suspend fun save(
        tx: Transaction,
        app: InstalledApp,
        manifest: Manifest,
        changeId: String,
        actor: Actor,
        tool: UsedTool?,
        changes: List<RecordChange>,
        requestId: String? = null,
    ): Receipt {
        val now = clock.wallMillis()
        val receipt = Receipt(changeId, app.appId, app.name, actor, tool, changes, savedAt = now, requestId = requestId)
        // Before anything that depends on saved data, so that past the limit every answer is the same.
        if (requestId != null) requireCalm(tx, requestId, receipt)
        val usageBefore = tx.recordUsage(app.appId)
        for (change in changes) write(tx, app.appId, change, now)
        tx.findDuplicate(app.appId, manifest.dataTypes, changes)?.let {
            if (requestId != null) duplicates += now
            throw it.refusal(mayRead = tx.access(app.appId).read)
        }
        if (receipt.sizeBytes > Gateway.MAX_HISTORY_BYTES) {
            refuse(RefusalCode.LIMIT_REACHED, "This change is too large to save at once. Nothing was saved.")
        }
        requireRoom(tx, app, usageBefore)
        tx.addReceipt(receipt)
        // The newest receipt always fits by itself, so this ends before reaching it.
        while (true) {
            val history = tx.receiptUsage(app.appId)
            if (history.count <= Gateway.MAX_HISTORY && history.bytes <= Gateway.MAX_HISTORY_BYTES) break
            tx.deleteOldestReceipt(app.appId)
        }
        return receipt
    }

    private suspend fun write(tx: Transaction, appId: String, change: RecordChange, now: Long) {
        val current = tx.record(appId, change.recordId)
        if (current?.version != change.before?.version) refuse(
            RefusalCode.RECORD_CHANGED,
            "The ${change.typeTitle} has changed since. Nothing was saved.",
        )
        val after = change.after
        if (after == null) {
            tx.deleteRecord(appId, change.recordId)
        } else {
            tx.putRecord(
                Record(
                    appId,
                    change.recordId,
                    change.type,
                    after.version,
                    after.data,
                    after.createdAt,
                    updatedAt = now,
                ),
            )
        }
    }

    /** Called after writing. A full app can still make its data smaller. */
    suspend fun requireRoom(tx: ReadTransaction, app: InstalledApp, before: Usage) {
        val after = tx.recordUsage(app.appId)
        val tooMany = after.count > Gateway.MAX_RECORDS && after.count > before.count
        val tooLarge = after.bytes > Gateway.MAX_RECORDS_BYTES && after.bytes > before.bytes
        if (tooMany || tooLarge) refuse(
            RefusalCode.LIMIT_REACHED,
            "${app.name} has reached its storage limit. Delete something first. Nothing was saved.",
        )
    }

    /** Past these limits the assistant has to stop. A person's own changes don't count and are not limited. */
    private suspend fun requireCalm(tx: ReadTransaction, requestId: String, receipt: Receipt) {
        require(REQUEST_ID.matches(requestId)) { "Not a request id" }
        if (receipt.sizeBytes > Gateway.MAX_REQUESTED_BYTES) refuse(
            RefusalCode.LIMIT_REACHED,
            "This change is too large for the assistant to save at once. Nothing was saved.",
        )
        val since = receipt.savedAt - Gateway.REQUESTED_WITHIN_MILLIS
        val recent = tx.requestedSince(since)
        duplicates.removeAll { it < since }
        val kinds = tx.requestedKindsSince(since) + receipt.changes.map { it.kind }
        val tooMany = recent.count + duplicates.size >= Gateway.MAX_REQUESTED ||
            kinds.size > Gateway.MAX_REQUESTED_ITEMS ||
            kinds.count { it == ChangeKind.DELETE } > Gateway.MAX_REQUESTED_DELETIONS
        if (tooMany || recent.bytes + receipt.sizeBytes > Gateway.MAX_REQUESTED_BYTES) refuse(
            RefusalCode.LIMIT_REACHED,
            "The assistant has changed a lot in a short time, so it has to stop. This change was not saved. " +
                "It can go on in a few minutes.",
        )
        // Otherwise one request could grow for ever, until undoing it fails or reverses far too much.
        if ((tx.receiptsOf(requestId).firstOrNull()?.savedAt ?: since) < since) refuse(
            RefusalCode.LIMIT_REACHED,
            "This request has taken too long. This change was not saved.",
        )
    }

    private companion object {
        val REQUEST_ID = Regex("[A-Za-z0-9-]{8,64}")
    }
}
