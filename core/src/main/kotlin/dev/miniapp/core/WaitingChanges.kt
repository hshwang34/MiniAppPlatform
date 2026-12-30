package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The changes the assistant proposed, until they are saved, cancelled or too old. */
internal class WaitingChanges(
    private val store: Store,
    private val clock: Clock,
    private val newId: () -> String,
    private val isLocked: () -> Boolean,
    private val catalog: Catalog,
    private val saving: Saving,
    private val memory: AssistantMemory,
    private val versions: Versions,
) {
    /**
     * Waiting changes live only in memory, so an unconfirmed change can never outlive the app process.
     * Entries are only read or changed inside a store transaction, with two exceptions: [confirm] marks what it
     * saved after its transaction, and [removed] comes after the one that removed the app. These two can meet, so an
     * entry is always changed in one step, and never written back from an older reading.
     */
    private val waiting = ConcurrentHashMap<String, PendingChange>()

    /**
     * Held from the start of a save until its change is marked as saved, and while one is cancelled. Always taken
     * before the store's own turn, never inside a transaction.
     */
    private val confirming = Mutex()

    /** @param tx the transaction that found that the assistant may propose this. */
    suspend fun add(
        tx: ReadTransaction,
        app: InstalledApp,
        manifest: Manifest,
        tool: Tool,
        changes: List<RecordChange>,
    ): PendingChange {
        val now = clock.monotonicMillis()
        waiting.values.removeIf { now - it.expiresAt > FORGET_EXPIRED_AFTER_MILLIS }
        val change = PendingChange(
            changeId = newId(),
            appId = app.appId,
            appName = app.name,
            tool = UsedTool(tool.label, tool.provider),
            changes = changes,
            preview = changes.map { it.preview(manifest.dataType(it.type)) },
            expiresAt = now + Gateway.CONFIRM_WITHIN_MILLIS,
            revision = app.revision,
            carries = tx.carried(),
            conflict = tx.findDuplicate(app.appId, manifest.dataTypes, changes)?.reason,
        )
        waiting[change.changeId] = change
        // Never the new one, also when others came at the same moment.
        while (waiting.size > MAX_WAITING) {
            waiting.remove(waiting.values.filter { it !== change }.minBy { it.expiresAt }.changeId)
        }
        return change
    }

    /** While one change is saved, no other caller can take it for saved or cancel it. */
    suspend fun confirm(changeId: String, requestId: String?): Receipt = confirming.withLock {
        // Once started it goes through to the end, or a save that nobody waits for any more would keep waiting.
        withContext(NonCancellable) {
            val (receipt, savedNow) = store.transaction { tx ->
                val before = tx.receipt(changeId)
                (before ?: save(tx, changeId, requestId)) to (before == null)
            }
            // Only now is it certain. A transaction can still fail after its last write.
            if (savedNow) {
                waiting.computeIfPresent(changeId) { _, change ->
                    change.copy(changes = emptyList(), blockedBy = alreadySaved())
                }
                versions.changedElsewhere(receipt.appId)
            }
            versions.changed()
            receipt
        }
    }

    /** Checks everything about a waiting change once more and saves it. */
    private suspend fun save(tx: Transaction, changeId: String, requestId: String?): Receipt {
        val change = waiting[changeId]
            ?: refuse(RefusalCode.CHANGE_NOT_WAITING, "This change is not waiting, so nothing was saved now.")
        change.blockedBy?.let { throw Refusal(it.code, it.message) }
        if (clock.monotonicMillis() >= change.expiresAt) refuse(
            RefusalCode.CHANGE_EXPIRED,
            "This change waited too long and expired. Nothing was saved.",
        )
        val app = tx.requireRevision(change.appId, change.revision)
        if (!tx.access(app.appId).change) throw assistantChangeOff(app.name)
        if (requestId != null) requireUnlocked(isLocked)
        val manifest = Manifest.parse(app.manifestText, catalog)
        if (manifest.webAddresses.isNotEmpty()) throw neverChangedByAssistant(app.name)
        val receipt = saving.save(tx, app, manifest, changeId, Actor.ASSISTANT, change.tool, change.changes, requestId)
        memory.markWritten(tx, app.appId, change.carries)
        return receipt
    }

    suspend fun cancel(changeId: String) {
        confirming.withLock {
            store.transaction { tx ->
                if (tx.receipt(changeId) != null) throw alreadySaved()
                if (waiting[changeId]?.blockedBy?.code == RefusalCode.CHANGE_ALREADY_SAVED) throw alreadySaved()
                waiting.remove(changeId)
            }
        }
    }

    /**
     * The assistant may no longer change this app. Turning access back on must not revive a change that was waiting
     * when it went off. Called inside the transaction that turns it off.
     */
    fun changesOff(appId: String) {
        changeAll(appId) { it.copy(blockedBy = assistantChangeOff(it.appName)) }
    }

    /** Forgets the contents of what waited for this app. A late tap still gets the right explanation. */
    fun removed(app: InstalledApp) {
        changeAll(app.appId) { change ->
            val saved = change.blockedBy?.takeIf { it.code == RefusalCode.CHANGE_ALREADY_SAVED }
            change.copy(
                changes = emptyList(),
                preview = emptyList(),
                conflict = null,
                blockedBy = saved ?: wasRemoved(app.name),
            )
        }
    }

    private fun changeAll(appId: String, change: (PendingChange) -> PendingChange) {
        for (id in waiting.keys) waiting.computeIfPresent(id) { _, old -> if (old.appId == appId) change(old) else old }
    }

    private companion object {
        const val MAX_WAITING = 20

        /** Expired changes are kept briefly so a late tap gets the right explanation. */
        const val FORGET_EXPIRED_AFTER_MILLIS = 600_000L
    }
}

internal fun wasRemoved(appName: String) =
    Refusal(RefusalCode.APP_NOT_FOUND, "$appName was removed. Nothing was saved.")

private fun alreadySaved() = Refusal(RefusalCode.CHANGE_ALREADY_SAVED, "This change was already saved.")
