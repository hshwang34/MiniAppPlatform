package dev.miniapp.core

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Runs one tool call in the app's own code, isolated from the app's visible screen. */
fun interface ToolExecutor {
    /** Returns the MCP tool result. Must release everything it started, even when cancelled. */
    suspend fun execute(call: ToolCall): JsonObject
}

/** A change the assistant proposed. Nothing in it has been saved. */
data class PendingChange(
    val changeId: String,
    val appId: String,
    val appName: String,
    val toolLabel: String,
    val changes: List<RecordChange>,
    /** On [Clock.monotonicMillis]. */
    val expiresAt: Long,
    internal val revision: String,
    internal val blockedBy: Refusal? = null,
)

sealed interface ToolOutcome {
    data class Completed(val result: JsonObject) : ToolOutcome
    data class NeedsConfirmation(val change: PendingChange) : ToolOutcome
}

/**
 * The only route from mini-apps and the assistant to stored data.
 *
 * Every rule that guards a write is checked inside the same [Store.transaction] as the write.
 */
class Gateway(
    internal val store: Store,
    private val files: AppFiles,
    private val executor: ToolExecutor,
    private val clock: Clock,
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "") },
) {
    /**
     * Waiting changes live only in memory, so an unconfirmed change can never outlive the app process.
     * Entries are only read or changed inside a store transaction.
     */
    private val waiting = ConcurrentHashMap<String, PendingChange>()
    private val toolLock = Mutex()

    private val _version = MutableStateFlow(0)
    /** Goes up whenever apps, access or saved data change. */
    val version: StateFlow<Int> = _version.asStateFlow()

    // Installing

    suspend fun install(pkg: VerifiedPackage): InstalledApp {
        val manifest = pkg.manifest
        val installed = store.transaction { tx ->
            val current = tx.appByPackage(manifest.id)
            if (current != null) {
                if (current.signerId != pkg.signerId) refuse(
                    RefusalCode.PACKAGE_OTHER_SIGNER,
                    "${current.name} is already installed from a different developer.",
                )
                if (manifest.versionCode < current.versionCode) refuse(
                    RefusalCode.PACKAGE_OLDER_VERSION,
                    "A newer version of ${current.name} is already installed.",
                )
                if (manifest.versionCode == current.versionCode) refuse(
                    RefusalCode.PACKAGE_SAME_VERSION,
                    "This version of ${current.name} is already installed.",
                )
            }
            val app = InstalledApp(
                appId = current?.appId ?: newId(),
                packageId = manifest.id,
                name = manifest.name,
                version = manifest.version,
                versionCode = manifest.versionCode,
                revision = pkg.revision,
                signerId = pkg.signerId,
                manifestText = pkg.manifestText,
                installedAt = clock.wallMillis(),
            )
            files.write(app.appId, app.revision, pkg.webFiles)
            tx.putApp(app)
            if (current != null && !Manifest.parse(current.manifestText).asksForSameAs(manifest)) {
                tx.setAccess(app.appId, AssistantAccess())
            }
            app
        }
        files.deleteOtherRevisions(installed.appId, installed.revision)
        changed()
        return installed
    }

    suspend fun apps(): List<InstalledApp> = store.transaction { it.apps() }

    suspend fun app(appId: String): InstalledApp = store.transaction { it.requireApp(appId) }

    // Assistant access

    suspend fun assistantAccess(appId: String): AssistantAccess = store.transaction { it.access(appId) }

    suspend fun setAssistantAccess(appId: String, access: AssistantAccess) {
        store.transaction { tx ->
            tx.requireApp(appId)
            tx.setAccess(appId, access)
            if (!access.change) {
                // Turning access back on must not revive a change that was waiting when it went off.
                for (change in waiting.values.filter { it.appId == appId }) {
                    waiting[change.changeId] = change.copy(blockedBy = assistantChangeOff(change.appName))
                }
            }
        }
        changed()
    }

    // Mini-app screens

    /** Opens a session for the visible screen, where the person's own saves happen immediately. */
    suspend fun openScreen(appId: String): AppSession {
        val app = app(appId)
        return AppSession(this, app, Manifest.parse(app.manifestText), SessionMode.Touch)
    }

    // Tools

    /** Runs a tool for the assistant. A changing tool only ever produces a proposal. */
    suspend fun callTool(appId: String, toolName: String, arguments: JsonObject): ToolOutcome {
        val app = app(appId)
        val manifest = Manifest.parse(app.manifestText)
        val tool = manifest.tool(toolName)
            ?: refuse(RefusalCode.TOOL_NOT_FOUND, "${app.name} has no tool called $toolName.")
        store.transaction { it.requireToolAccess(app, tool) }
        firstProblem(tool.inputSchema, arguments)?.let {
            refuse(RefusalCode.INVALID_INPUT, "${tool.label} can't use that input. $it")
        }

        val mode = if (tool.readOnly) SessionMode.AssistantRead else SessionMode.AssistantChange()
        val session = AppSession(this, app, manifest, mode)
        val result = try {
            toolLock.withLock {
                withTimeout(TOOL_TIMEOUT_MILLIS) { executor.execute(ToolCall(session, tool, arguments, newId())) }
            }
        } catch (e: TimeoutCancellationException) {
            throw Refusal(
                RefusalCode.TOOL_TIMED_OUT,
                "${app.name} took too long and was stopped. Nothing was saved.",
                e,
            )
        } finally {
            session.close()
        }
        if ((result["isError"] as? JsonPrimitive)?.content == "true") refuse(
            RefusalCode.TOOL_FAILED,
            "${app.name} could not finish ${tool.label}. Nothing was saved.",
        )

        return store.transaction { tx ->
            // Access may have been turned off, or the app updated, while the tool ran.
            tx.requireToolAccess(app, tool)
            val changes = (mode as? SessionMode.AssistantChange)?.staged.orEmpty().toList()
            if (changes.isEmpty()) return@transaction ToolOutcome.Completed(result)
            val now = clock.monotonicMillis()
            waiting.values.removeIf { now - it.expiresAt > FORGET_EXPIRED_AFTER_MILLIS }
            val change = PendingChange(
                changeId = newId(),
                appId = app.appId,
                appName = app.name,
                toolLabel = tool.label,
                changes = changes,
                expiresAt = now + CONFIRM_WITHIN_MILLIS,
                revision = app.revision,
            )
            waiting[change.changeId] = change
            ToolOutcome.NeedsConfirmation(change)
        }
    }

    /** Saves a waiting change. Confirming again returns the first receipt and saves nothing more. */
    suspend fun confirm(changeId: String): Receipt {
        val receipt = store.transaction { tx ->
            tx.receipt(changeId)?.let { return@transaction it }
            val change = waiting[changeId]
                ?: refuse(RefusalCode.CHANGE_NOT_WAITING, "This change is no longer waiting. Nothing was saved.")
            change.blockedBy?.let { throw Refusal(it.code, it.message) }
            if (clock.monotonicMillis() >= change.expiresAt) refuse(
                RefusalCode.CHANGE_EXPIRED,
                "This change waited too long and expired. Nothing was saved.",
            )
            val app = tx.requireRevision(change.appId, change.revision)
            if (!tx.access(app.appId).change) throw assistantChangeOff(app.name)
            tx.save(app, changeId, Actor.ASSISTANT, change.toolLabel, change.changes)
        }
        waiting.remove(changeId)
        changed()
        return receipt
    }

    suspend fun cancel(changeId: String) {
        store.transaction { tx ->
            if (tx.receipt(changeId) != null) refuse(
                RefusalCode.CHANGE_ALREADY_SAVED,
                "This change was already saved. You can undo it in Activity.",
            )
            waiting.remove(changeId)
        }
    }

    // Activity

    suspend fun activity(limit: Int = 100): List<Receipt> = store.transaction { it.receipts(limit) }

    /** Reverses a saved change completely, or refuses and changes nothing. */
    suspend fun undo(changeId: String) {
        store.transaction { tx ->
            val receipt = tx.receipt(changeId)
                ?: refuse(RefusalCode.UNDO_NOT_POSSIBLE, "This change could not be found.")
            if (receipt.undoneAt != null) {
                refuse(RefusalCode.UNDO_NOT_POSSIBLE, "This change was already undone.")
            }
            val now = clock.wallMillis()
            for (change in receipt.changes.asReversed()) {
                val current = tx.record(receipt.appId, change.recordId)
                if (current?.version != change.after?.version) refuse(
                    RefusalCode.UNDO_NOT_POSSIBLE,
                    "This can't be undone because the ${change.typeTitle} has changed since.",
                )
                val before = change.before
                if (before == null) {
                    tx.deleteRecord(receipt.appId, change.recordId)
                } else {
                    // The version keeps going up, so older receipts can't match the restored record.
                    val version = maxOf(before.version, change.after?.version ?: 0) + 1
                    tx.putRecord(
                        Record(
                            receipt.appId, change.recordId, change.type, version,
                            before.data, before.createdAt, updatedAt = now,
                        ),
                    )
                }
            }
            tx.markUndone(changeId, now)
        }
        changed()
    }

    // Used by AppSession

    internal suspend fun saveFromTouch(tx: Store.Transaction, app: InstalledApp, change: RecordChange) {
        tx.save(app, newId(), Actor.TOUCH, toolLabel = null, listOf(change))
    }

    internal fun changed() = _version.update { it + 1 }

    internal fun newRecordId() = newId()

    internal fun wallMillis() = clock.wallMillis()

    private suspend fun Store.Transaction.save(
        app: InstalledApp,
        changeId: String,
        actor: Actor,
        toolLabel: String?,
        changes: List<RecordChange>,
    ): Receipt {
        val now = clock.wallMillis()
        for (change in changes) {
            val current = record(app.appId, change.recordId)
            if (current?.version != change.before?.version) refuse(
                RefusalCode.RECORD_CHANGED,
                "The ${change.typeTitle} has changed since. Nothing was saved.",
            )
            val after = change.after
            if (after == null) {
                deleteRecord(app.appId, change.recordId)
            } else {
                if (current == null && countRecords(app.appId) >= MAX_RECORDS) refuse(
                    RefusalCode.LIMIT_REACHED,
                    "${app.name} has reached its storage limit.",
                )
                putRecord(
                    Record(
                        app.appId, change.recordId, change.type, after.version,
                        after.data, after.createdAt, updatedAt = now,
                    ),
                )
            }
        }
        val receipt = Receipt(changeId, app.appId, app.name, actor, toolLabel, changes, savedAt = now)
        addReceipt(receipt)
        return receipt
    }

    companion object {
        const val CONFIRM_WITHIN_MILLIS = 60_000L
        const val TOOL_TIMEOUT_MILLIS = 10_000L
        internal const val MAX_RECORDS = 10_000

        /** Expired changes are kept briefly so a late tap gets the right explanation. */
        private const val FORGET_EXPIRED_AFTER_MILLIS = 600_000L
    }
}

internal suspend fun Store.Transaction.requireApp(appId: String): InstalledApp =
    app(appId) ?: refuse(RefusalCode.APP_NOT_FOUND, "This mini-app is not installed.")

internal suspend fun Store.Transaction.requireRevision(appId: String, revision: String): InstalledApp {
    val app = requireApp(appId)
    if (app.revision != revision) {
        refuse(RefusalCode.APP_UPDATED, "${app.name} was updated. Open it again and retry.")
    }
    return app
}

private suspend fun Store.Transaction.requireToolAccess(app: InstalledApp, tool: Tool) {
    requireRevision(app.appId, app.revision)
    val access = access(app.appId)
    if (tool.readOnly) {
        if (!access.read) throw assistantReadOff(app.name)
    } else {
        if (!access.change) throw assistantChangeOff(app.name)
    }
}

internal fun assistantReadOff(appName: String) = Refusal(
    RefusalCode.ASSISTANT_READ_OFF,
    "The assistant isn't allowed to read $appName. You can turn this on in Access.",
)

internal fun assistantChangeOff(appName: String) = Refusal(
    RefusalCode.ASSISTANT_CHANGE_OFF,
    "The assistant isn't allowed to change $appName. You can turn this on in Access.",
)
