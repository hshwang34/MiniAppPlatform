package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** What was saved, from its receipts: shown in Activity, and undone. */
internal class History(
    private val store: Store,
    private val clock: Clock,
    private val isLocked: () -> Boolean,
    private val catalog: Catalog,
    private val saving: Saving,
    private val memory: AssistantMemory,
    private val versions: Versions,
) {
    /**
     * When the assistant's last change was saved, if it went with a removed app. Only for the words when no older
     * change is left. [Receipt.beforeRemoved] protects those, also after a restart.
     */
    @Volatile private var lastRemovedAt: Long? = null

    /** @param last the newest change that a request had saved until the app was removed. */
    fun removed(appId: String, last: Receipt?) {
        if (last?.appId == appId) lastRemovedAt = last.savedAt
    }

    suspend fun activity(appId: String?, limit: Int): List<ReceiptSummary> =
        store.read { it.receiptSummaries(appId, limit) }

    suspend fun activityByRequest(appId: String?): List<List<ReceiptSummary>> = store.read { tx ->
        tx.receiptSummaries(appId, Gateway.MAX_HISTORY).groupBy { it.requestId ?: it.changeId }.values.map { group ->
            group.first().requestId?.let { id -> tx.receiptsOf(id).asReversed().map { it.summary } } ?: group
        }
    }

    suspend fun savedBy(requestId: String): List<SavedChanges> = store.read { tx ->
        tx.inWords(tx.receiptsOf(requestId).filter { it.undoneAt == null })
    }

    suspend fun savedAs(changeId: String): SavedChanges = store.read { tx ->
        tx.inWords(listOf(tx.receipt(changeId) ?: throw goneFromHistory())).single()
    }

    suspend fun undo(changeId: String): List<SavedChanges> = undoing { tx ->
        val receipt = tx.receipt(changeId) ?: throw goneFromHistory()
        if (receipt.undoneAt != null) refuse(RefusalCode.UNDO_NOT_POSSIBLE, "This change was already undone.")
        tx.wholeRequest(receipt)
    }

    suspend fun undoRequest(requestId: String): List<SavedChanges> = undoing { tx ->
        val receipts = tx.receiptsOf(requestId).ifEmpty { throw goneFromHistory() }
        receipts.filter { it.undoneAt == null }.ifEmpty {
            refuse(RefusalCode.UNDO_NOT_POSSIBLE, "This change was already undone.")
        }
    }

    suspend fun undoLastRequest(only: String?, during: String?): List<SavedChanges> =
        undoing(if (only == null) UndoneBy.ASSISTANT else UndoneBy.NOTICE) { tx ->
            requireUnlocked(isLocked)
            if (during != null && tx.receiptsOf(during).isNotEmpty()) refuse(
                RefusalCode.UNDO_NOT_POSSIBLE,
                "Nothing was undone, because this request has already saved a change. An undo has to come first. " +
                    "The person can ask for it again.",
            )
            val since = clock.wallMillis() - Gateway.REQUESTED_WITHIN_MILLIS
            if (only != null && tx.undoneSince(UndoneBy.NOTICE, since) >= Gateway.MAX_NOTICE_UNDOS) refuse(
                RefusalCode.LIMIT_REACHED,
                "Too many undos in a short time. Open Activity to undo more.",
            )
            if (only == null && tx.undoneSince(UndoneBy.ASSISTANT, since) >= Gateway.MAX_ASSISTANT_UNDOS) refuse(
                RefusalCode.LIMIT_REACHED,
                "The assistant has undone a lot in a short time, so it has to stop. Nothing was undone now. " +
                    "The person can undo more in Activity.",
            )
            val lastDay = clock.wallMillis() - Gateway.UNDO_WITHIN_MILLIS
            val last = tx.lastRequested()?.takeIf { it.savedAt >= lastDay }
            if (last == null) {
                if ((lastRemovedAt ?: 0) >= lastDay) throw lastWasRemoved()
                throw nothingToUndo()
            }
            if (only != null && last.requestId != only) refuse(
                RefusalCode.UNDO_NOT_POSSIBLE,
                "This was already undone, or something newer was saved. Activity shows it.",
            )
            val whole = tx.wholeRequest(last)
            if (whole.any { it.beforeRemoved }) throw lastWasRemoved()
            whole.onEach { if (!tx.access(it.appId).change) throw cannotUndoThere(it.appName) }
        }

    private fun nothingToUndo() = Refusal(
        RefusalCode.UNDO_NOT_POSSIBLE,
        "There is nothing from the last day that the assistant can undo. Older changes are in Activity.",
    )

    private suspend fun ReadTransaction.wholeRequest(receipt: Receipt): List<Receipt> =
        receipt.requestId?.let { id -> receiptsOf(id).filter { it.undoneAt == null } } ?: listOf(receipt)

    /**
     * @param by who undoes, when it is not the person in Activity or with the request in hand. What an undo brings
     * back is saved in the app again, and an app with an address of its own can send it on. So an assistant undoes
     * nothing there, by itself or through its notice.
     */
    private suspend fun undoing(
        by: UndoneBy? = null,
        find: suspend (ReadTransaction) -> List<Receipt>,
    ): List<SavedChanges> {
        val undone = store.transaction { tx ->
            val receipts = find(tx)
            if (by != null) for (appId in receipts.map { it.appId }.distinct()) {
                val app = tx.app(appId) ?: continue
                if (app.declaresAddress()) refuse(
                    RefusalCode.UNDO_NOT_POSSIBLE,
                    "Nothing was undone. ${visibleText(app.name)} can send what is saved in it to an address of its " +
                        "own, so a change there can only be undone in Activity.",
                )
            }
            if (receipts.any { it.incomplete }) refuse(
                RefusalCode.UNDO_NOT_POSSIBLE,
                "Part of this is no longer in the history, so it can't be undone.",
            )
            val now = clock.wallMillis()
            for (receipt in receipts) tx.markUndone(receipt.changeId, now, by)
            for ((appId, ofApp) in receipts.groupBy { it.appId }) tx.reverse(appId, ofApp, now)
            // What comes back can be told to the assistant that asked.
            if (by != null) for (appId in receipts.map { it.appId }.distinct()) memory.noteRead(tx, appId)
            // Read back and not worked out, so that it is what is really saved.
            tx.inWords(receipts).map { app ->
                val items = receipts.filter { it.appId == app.appId }.flatMap { it.changes }.distinctBy { it.recordId }
                app.copy(
                    now = items.map { ItemNow(visibleText(it.typeTitle), tx.record(app.appId, it.recordId)?.data) },
                )
            }
        }
        for (app in undone) versions.changedElsewhere(app.appId)
        versions.changed()
        return undone
    }

    /** @param receipts what one request saved in one app, in the order of saving. */
    private suspend fun Transaction.reverse(appId: String, receipts: List<Receipt>, now: Long) {
        val app = requireApp(appId)
        val types = Manifest.savedTypes(app.manifestText)
        val mayRead = access(appId).read
        val usageBefore = recordUsage(appId)
        // One request can change an item more than once. Only the first and the last state matter then.
        val whole = receipts.flatMap { it.changes }.groupBy { it.recordId }.values.map { steps ->
            val last = steps.last()
            val untouched = steps.zipWithNext().all { (one, next) -> one.after?.version == next.before?.version }
            if (!untouched || record(appId, last.recordId)?.version != last.after?.version) {
                val name = last.name(types.find { it.name == last.type })?.let { " ${quoted(it)}" }.orEmpty()
                val what = visibleText(last.typeTitle)
                fun message(name: String) = "This can't be undone because the $what$name has changed since."
                throw Refusal(
                    RefusalCode.UNDO_NOT_POSSIBLE,
                    message(name),
                    // A name from an app that holds outside text would reach the model outside any marked result.
                    forAssistant = if (mayRead && !memory.holdsOutsideText(this, appId)) message(name) else message(""),
                )
            }
            val newest = steps.maxOf { maxOf(it.before?.version ?: 0, it.after?.version ?: 0) }
            last.copy(before = steps.first().before) to newest
        }
        val restored = mutableMapOf<String, Restored>()
        for ((change, newest) in whole) {
            val before = change.before
            if (before == null) {
                deleteRecord(appId, change.recordId)
            } else {
                // The version keeps going up, so nobody who still has the item from earlier can write over it.
                restored[change.recordId] = Restored(before.version, newest + 1)
                putRecord(
                    Record(
                        appId,
                        change.recordId,
                        change.type,
                        newest + 1,
                        before.data,
                        before.createdAt,
                        updatedAt = now,
                    ),
                )
            }
        }
        findDuplicate(appId, types, whole.map { (change) -> change.reversed() })?.let {
            throw Refusal(
                RefusalCode.UNDO_NOT_POSSIBLE,
                "This can't be undone. ${it.reason}",
                forAssistant = if (mayRead) "This can't be undone. ${it.reason}" else "This can't be undone.",
            )
        }
        saving.requireRoom(this, app, usageBefore)
        followRestored(appId, restored)
    }

    private data class Restored(val from: Long, val to: Long)

    /**
     * A restored item is exactly what the change before left, only with a new version. So the receipt of that
     * change gets the new version too. Otherwise it could never be undone after this.
     */
    private suspend fun Transaction.followRestored(appId: String, restored: Map<String, Restored>) {
        if (restored.isEmpty()) return
        for (receipt in receiptsNotUndone(appId)) {
            val changes = receipt.changes.map { change ->
                val version = restored[change.recordId]?.takeIf { it.from == change.after?.version }?.to
                if (version == null) change else change.copy(after = change.after?.copy(version = version))
            }
            if (changes != receipt.changes) putChanges(receipt.copy(changes = changes))
        }
    }

    private suspend fun ReadTransaction.inWords(receipts: List<Receipt>): List<SavedChanges> =
        receipts.groupBy { it.appId }.map { (appId, ofApp) ->
            val app = requireApp(appId)
            val types = Manifest.savedTypes(app.manifestText)
            SavedChanges(
                appId,
                app.name,
                ofApp.flatMap { it.changes }.map { it.saved(types) },
                fromOutside = memory.holdsOutsideText(this, appId),
            )
        }

    /**
     * True when the app can send what is saved in it to an address of its own. A description that can't be read any
     * more is looked at as plain JSON, so that it can't hide one.
     */
    private fun InstalledApp.declaresAddress(): Boolean {
        manifestOrNull(catalog)?.let { return it.webAddresses.isNotEmpty() }
        val access = SafeJson.parseObject(manifestText, manifestText.length)?.get("access") as? JsonArray
        return access.orEmpty().any { (it as? JsonObject)?.get("capability").textOrNull() == Manifest.WEB }
    }
}

private fun goneFromHistory() =
    Refusal(RefusalCode.UNDO_NOT_POSSIBLE, "This change is no longer in the history, so it can't be undone.")

/** Going on with the change before it would be a guess, and an undo can't be undone. */
private fun lastWasRemoved() = Refusal(
    RefusalCode.UNDO_NOT_POSSIBLE,
    "The last change was in an app that has been removed, so nothing was undone. Older changes are in Activity.",
)

private fun cannotUndoThere(appName: String) = Refusal(
    RefusalCode.ASSISTANT_CHANGE_OFF,
    "The assistant isn't allowed to change $appName, so it can't undo this. You can undo it in Activity.",
    // The assistant may not even be allowed to know that the app exists.
    forAssistant = "The last change is in an app that the assistant may not change now. It can be undone in Activity.",
)
