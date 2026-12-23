package dev.miniapp.core

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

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
    val tool: UsedTool,
    val changes: List<RecordChange>,
    /** The same changes, made safe to show. */
    val preview: List<ChangePreview>,
    /** On [Clock.monotonicMillis]. */
    val expiresAt: Long,
    internal val revision: String,
    internal val blockedBy: Refusal? = null,
    /**
     * Why this can't be saved as things are now, for the approval screen. Like the rest of this class, it is
     * not for the assistant, which only hears that the change is waiting and later that it was not approved.
     */
    val conflict: String? = null,
)

sealed interface ToolOutcome {
    /** The only part of an outcome the assistant may be given, as an MCP tool result. */
    val forAssistant: JsonObject

    /** Holds the app's own result. Only used while the assistant may read the app. */
    data class Completed(
        val result: JsonObject,
        /** The same result for the person, when a platform tool found something. */
        val found: FoundItems? = null,
    ) : ToolOutcome {
        override val forAssistant get() = result
    }

    /** A changing tool finished without changes, and the assistant may not see the app's result. */
    data object NothingToChange : ToolOutcome {
        const val MESSAGE = "The tool finished. There was nothing to change."
        override val forAssistant = platformResult(MESSAGE)
    }

    /** [change] is the preview for the person. It can hold saved data, so it is not for the assistant. */
    data class NeedsConfirmation(val change: PendingChange) : ToolOutcome {
        override val forAssistant get() = platformResult("The change is waiting for the person to confirm it.")
    }
}

private fun platformResult(text: String) = buildJsonObject {
    putJsonArray("content") {
        addJsonObject {
            put("type", "text")
            put("text", text)
        }
    }
}

/**
 * The only route from mini-apps and the assistant to stored data.
 *
 * Every rule that guards a write is checked inside the same [Store.transaction] as the write.
 */
class Gateway(
    private val store: Store,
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

    /**
     * How often each kind of access was turned off, by app. A tool that ran across such a moment is
     * treated as not allowed, even if access is on again. Only used inside a store transaction.
     */
    private val timesOff = ConcurrentHashMap<String, TimesOff>()

    private data class TimesOff(val read: Int = 0, val change: Int = 0)

    private val _version = MutableStateFlow(0)
    /** Goes up whenever apps, access or saved data change. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** How often each app's data was changed by anything but its own open screen. */
    private val changesElsewhere = MutableStateFlow<Map<String, Int>>(emptyMap())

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
            if (manifest.name != current?.name) tx.requireDistinctName(manifest)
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
            val board = arrange(tx.tiles(), tx.apps())
            tx.putApp(app)
            tx.setTiles(arrange(board, tx.apps()))
            if (current != null && !Manifest.parse(current.manifestText).asksForSameAs(manifest)) {
                tx.setAccess(app.appId, AssistantAccess())
            }
            app
        }
        files.deleteOtherRevisions(installed.appId, installed.revision)
        changed()
        return installed
    }

    private suspend fun ReadTransaction.requireDistinctName(manifest: Manifest) {
        val other = apps().find { it.packageId != manifest.id && looksTwice(listOf(it.name, manifest.name)) }
            ?: return
        refuse(
            RefusalCode.PACKAGE_NAME_TAKEN,
            "You already have a different mini-app called ${other.name}. This one was not installed, " +
                "because its name looks the same.",
        )
    }

    suspend fun apps(): List<InstalledApp> = store.read { it.apps() }

    suspend fun app(appId: String): InstalledApp = store.read { it.requireApp(appId) }

    /** The homepage, in order. For the person, who may always know how many items an app has saved. */
    suspend fun board(): List<BoardApp> = store.read { tx ->
        val apps = tx.apps()
        val byId = apps.associateBy { it.appId }
        arrange(tx.tiles(), apps).map {
            BoardApp(byId.getValue(it.appId), it.size, tx.recordUsage(it.appId).count)
        }
    }

    /** For the person only. The assistant and mini-apps have no way to change the board. */
    suspend fun moveTile(appId: String, to: Int) = updateBoard(appId) { move(it, appId, to) }

    suspend fun resizeTile(appId: String, size: TileSize) = updateBoard(appId) { resize(it, appId, size) }

    /** Starts from the board as it is saved now, so an app installed in the meantime keeps its tile. */
    private suspend fun updateBoard(appId: String, update: (List<Tile>) -> List<Tile>) {
        store.transaction { tx ->
            tx.requireApp(appId)
            tx.setTiles(update(arrange(tx.tiles(), tx.apps())))
        }
        changed()
    }

    // Assistant access

    suspend fun assistantAccess(appId: String): AssistantAccess = store.read { it.access(appId) }

    suspend fun setAssistantAccess(appId: String, access: AssistantAccess) = updateAssistantAccess(appId) { access }

    /** Changes access as one step, so two changes at the same time can't undo each other. */
    suspend fun updateAssistantAccess(appId: String, update: (AssistantAccess) -> AssistantAccess) {
        store.transaction { tx ->
            tx.requireApp(appId)
            val access = update(tx.access(appId))
            tx.setAccess(appId, access)
            val off = timesOff[appId] ?: TimesOff()
            timesOff[appId] = TimesOff(
                read = if (access.read) off.read else off.read + 1,
                change = if (access.change) off.change else off.change + 1,
            )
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
        val scope = AppScope(app, Manifest.parse(app.manifestText), forAssistant = false)
        val writer = SavingWriter(
            scope, newId, clock, store,
            save = { tx, change ->
                tx.save(app, scope.manifest, newId(), Actor.TOUCH, tool = null, changes = listOf(change))
            },
            saved = ::changed,
        )
        // Only this app's changes, because an app must not notice when another one is used.
        val changes = changesElsewhere.map { it[appId] ?: 0 }.distinctUntilChanged().drop(1).map { }
        return AppSession(scope, RecordReader(scope, store.readOnly), writer, changes)
    }

    // Tools

    /**
     * Runs a tool for the assistant. The platform's own tools run here and never start the app's code.
     *
     * A changing tool only ever produces a proposal, and only when it
     * finishes: after an error, a crash or a time-out its staged changes are dropped with the session.
     */
    suspend fun callTool(appId: String, toolName: String, arguments: JsonObject): ToolOutcome {
        val app = app(appId)
        val manifest = Manifest.parse(app.manifestText)
        val basic = manifest.basicTools.find { it.tool.name == toolName }
        val tool = basic?.tool ?: manifest.tool(toolName)
            ?: refuse(RefusalCode.TOOL_NOT_FOUND, "${app.name} has no tool called $toolName.")
        val needsRead = tool.readOnly || basic?.needsRead == true
        val offBefore = store.transaction {
            it.requireToolAccess(app, tool, needsRead)
            timesOff[appId] ?: TimesOff()
        }
        firstProblem(tool.inputSchema, arguments)?.let {
            refuse(RefusalCode.INVALID_INPUT, "${tool.label} can't use that input. $it")
        }

        val scope = AppScope(app, manifest, forAssistant = true)
        val writer = if (tool.readOnly) null else {
            StagingWriter(scope, newId, clock, store.readOnly, needsRead, platformTool = basic != null)
        }
        val session = AppSession(scope, RecordReader(scope, store.readOnly), writer)
        val completed = try {
            if (basic != null) basic.run(session, arguments) else toolLock.withLock {
                withTimeout(TOOL_TIMEOUT_MILLIS) {
                    ToolOutcome.Completed(executor.execute(ToolCall(session, tool, arguments, newId())))
                }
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
        if ((completed.result["isError"] as? JsonPrimitive)?.content == "true") {
            writer?.itemExists?.let { exists ->
                // It names a saved item, so read access must have been on until now.
                val mayTell = store.transaction { tx ->
                    tx.requireToolAccess(app, tool, needsRead)
                    tx.access(appId).read && (timesOff[appId] ?: TimesOff()).read == offBefore.read
                }
                if (mayTell) throw exists
            }
            refuse(RefusalCode.TOOL_FAILED, "${app.name} could not finish ${tool.label}. Nothing was saved.")
        }

        val changes = writer?.staged().orEmpty()
        return store.transaction { tx ->
            // Access may have been turned off, or the app updated, while the tool ran.
            tx.requireToolAccess(app, tool, needsRead)
            val off = timesOff[appId] ?: TimesOff()
            val interrupted = needsRead && off.read != offBefore.read ||
                !tool.readOnly && off.change != offBefore.change
            if (interrupted) refuse(
                RefusalCode.ASSISTANT_ACCESS_CHANGED,
                "Access to ${app.name} was turned off while this ran, so the result was dropped. Try again.",
            )
            if (changes.isEmpty()) {
                // The result is written by the app and may hold its data, even if it read none just now.
                val mayRead = tx.access(app.appId).read && off.read == offBefore.read
                return@transaction if (mayRead) completed else ToolOutcome.NothingToChange
            }
            val now = clock.monotonicMillis()
            waiting.values.removeIf { now - it.expiresAt > FORGET_EXPIRED_AFTER_MILLIS }
            val change = PendingChange(
                changeId = newId(),
                appId = app.appId,
                appName = app.name,
                tool = UsedTool(tool.label, tool.provider),
                changes = changes,
                preview = changes.map { it.preview(manifest.dataType(it.type)) },
                expiresAt = now + CONFIRM_WITHIN_MILLIS,
                revision = app.revision,
                conflict = tx.findDuplicate(app.appId, manifest, changes)?.reason,
            )
            waiting[change.changeId] = change
            while (waiting.size > MAX_WAITING) waiting.remove(waiting.values.minBy { it.expiresAt }.changeId)
            ToolOutcome.NeedsConfirmation(change)
        }
    }

    /**
     * Saves a waiting change. Confirming again returns the first receipt and saves nothing more.
     *
     * Saving uses up the waiting entry, and entries are never stored or recreated, so a second save is
     * impossible even after the receipt has been dropped from the history.
     */
    suspend fun confirm(changeId: String): Receipt {
        var used: PendingChange? = null
        val receipt = try {
            store.transaction { tx ->
                tx.receipt(changeId)?.let { return@transaction it }
                val change = waiting[changeId]
                    ?: refuse(RefusalCode.CHANGE_NOT_WAITING, "This change is not waiting, so nothing was saved now.")
                change.blockedBy?.let { throw Refusal(it.code, it.message) }
                if (clock.monotonicMillis() >= change.expiresAt) refuse(
                    RefusalCode.CHANGE_EXPIRED,
                    "This change waited too long and expired. Nothing was saved.",
                )
                val app = tx.requireRevision(change.appId, change.revision)
                if (!tx.access(app.appId).change) throw assistantChangeOff(app.name)
                val manifest = Manifest.parse(app.manifestText)
                tx.save(app, manifest, changeId, Actor.ASSISTANT, change.tool, change.changes).also {
                    used = change
                    waiting[changeId] = change.copy(changes = emptyList(), blockedBy = alreadySaved())
                }
            }
        } catch (e: Throwable) {
            used?.let { waiting[changeId] = it } // The save was rolled back.
            throw e
        }
        used?.let { changedElsewhere(it.appId) }
        changed()
        return receipt
    }

    suspend fun cancel(changeId: String) {
        store.transaction { tx ->
            if (tx.receipt(changeId) != null) throw alreadySaved()
            waiting[changeId]?.blockedBy?.let { if (it.code == RefusalCode.CHANGE_ALREADY_SAVED) throw alreadySaved() }
            waiting.remove(changeId)
        }
    }

    // Activity

    /** Newest first. One app's list always fits in [MAX_HISTORY], so no other app can push it out. */
    suspend fun activity(appId: String? = null, limit: Int = MAX_HISTORY): List<ReceiptSummary> =
        store.read { it.receiptSummaries(appId, limit) }

    /** Reverses a saved change completely, or refuses and changes nothing. */
    suspend fun undo(changeId: String) {
        val appId = store.transaction { tx ->
            val receipt = tx.receipt(changeId)
                ?: refuse(
                    RefusalCode.UNDO_NOT_POSSIBLE,
                    "This change is no longer in the history, so it can't be undone.",
                )
            if (receipt.undoneAt != null) {
                refuse(RefusalCode.UNDO_NOT_POSSIBLE, "This change was already undone.")
            }
            val now = clock.wallMillis()
            val usageBefore = tx.recordUsage(receipt.appId)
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
            val manifest = Manifest.parse(tx.requireApp(receipt.appId).manifestText)
            tx.findDuplicate(receipt.appId, manifest, receipt.changes.map { it.reversed() })?.let {
                refuse(RefusalCode.UNDO_NOT_POSSIBLE, "This can't be undone. ${it.reason}")
            }
            tx.requireRoom(receipt.appId, receipt.appName, usageBefore)
            tx.markUndone(changeId, now)
            receipt.appId
        }
        changedElsewhere(appId)
        changed()
    }

    private fun changedElsewhere(appId: String) =
        changesElsewhere.update { it + (appId to (it[appId] ?: 0) + 1) }

    private fun changed() = _version.update { it + 1 }

    private suspend fun Transaction.save(
        app: InstalledApp,
        manifest: Manifest,
        changeId: String,
        actor: Actor,
        tool: UsedTool?,
        changes: List<RecordChange>,
    ): Receipt {
        val now = clock.wallMillis()
        val usageBefore = recordUsage(app.appId)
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
                putRecord(
                    Record(
                        app.appId, change.recordId, change.type, after.version,
                        after.data, after.createdAt, updatedAt = now,
                    ),
                )
            }
        }
        findDuplicate(app.appId, manifest, changes)?.let {
            throw it.refusal(mayRead = access(app.appId).read)
        }
        val receipt = Receipt(changeId, app.appId, app.name, actor, tool, changes, savedAt = now)
        if (receipt.sizeBytes > MAX_HISTORY_BYTES) {
            refuse(RefusalCode.LIMIT_REACHED, "This change is too large to save at once. Nothing was saved.")
        }
        requireRoom(app.appId, app.name, usageBefore)
        addReceipt(receipt)
        // The newest receipt always fits by itself, so this ends before reaching it.
        while (true) {
            val history = receiptUsage(app.appId)
            if (history.count <= MAX_HISTORY && history.bytes <= MAX_HISTORY_BYTES) break
            deleteOldestReceipt(app.appId)
        }
        return receipt
    }

    /** Called after writing. A full app can still make its data smaller. */
    private suspend fun ReadTransaction.requireRoom(appId: String, appName: String, before: Usage) {
        val after = recordUsage(appId)
        val tooMany = after.count > MAX_RECORDS && after.count > before.count
        val tooLarge = after.bytes > MAX_RECORDS_BYTES && after.bytes > before.bytes
        if (tooMany || tooLarge) refuse(
            RefusalCode.LIMIT_REACHED,
            "$appName has reached its storage limit. Delete something first. Nothing was saved.",
        )
    }

    companion object {
        const val CONFIRM_WITHIN_MILLIS = 60_000L
        const val TOOL_TIMEOUT_MILLIS = 10_000L

        // Limits for each app. Together they bound what one app can store to about 10 MB.
        internal const val MAX_RECORDS = 10_000
        internal const val MAX_RECORDS_BYTES = 8L * 1024 * 1024
        const val MAX_HISTORY = 200
        internal const val MAX_HISTORY_BYTES = 2L * 1024 * 1024

        private const val MAX_WAITING = 20

        /** Expired changes are kept briefly so a late tap gets the right explanation. */
        private const val FORGET_EXPIRED_AFTER_MILLIS = 600_000L
    }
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

private suspend fun ReadTransaction.requireToolAccess(app: InstalledApp, tool: Tool, needsRead: Boolean) {
    requireRevision(app.appId, app.revision)
    val access = access(app.appId)
    if (tool.readOnly) {
        if (!access.read) throw assistantReadOff(app.name)
    } else {
        if (!access.change) throw assistantChangeOff(app.name)
        if (needsRead && !access.read) throw changeNeedsRead(app.name)
    }
}

internal fun assistantReadOff(appName: String) = Refusal(
    RefusalCode.ASSISTANT_READ_OFF,
    "The assistant isn't allowed to read $appName. You can turn this on in Access.",
)

internal fun changeNeedsRead(appName: String) = Refusal(
    RefusalCode.ASSISTANT_READ_OFF,
    "Changing or deleting saved items also needs read access to $appName. You can turn this on in Access.",
)

internal fun assistantChangeOff(appName: String) = Refusal(
    RefusalCode.ASSISTANT_CHANGE_OFF,
    "The assistant isn't allowed to change $appName. You can turn this on in Access.",
)

private fun alreadySaved() = Refusal(RefusalCode.CHANGE_ALREADY_SAVED, "This change was already saved.")
