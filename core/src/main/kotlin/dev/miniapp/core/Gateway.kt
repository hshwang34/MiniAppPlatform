package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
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
    /** The private data the assistant had read when it proposed this. The changed app gets the mark for it. */
    internal val carries: Set<String> = emptySet(),
    internal val blockedBy: Refusal? = null,
    /**
     * Why this can't be saved as things are now, for the preview. Like the rest of this class, it is
     * not for the assistant.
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
        /** True for an app that holds text from outside. Then [result] is in its visible form and says so itself. */
        val fromOutside: Boolean = false,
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
 *
 * It is also the only route from a mini-app to the phone and the internet: grants, limits, the kept answers and the
 * request log live here. Every check that guards a read or a send is made inside the [Store.transaction] that also
 * writes the log line and the count.
 *
 * @param isLocked whether the phone is locked. The assistant then changes and undoes nothing, because nobody could see
 * it. The person's own changes don't depend on this.
 * @param outside what blocks, own addresses and notifications need. Without it a page is told that this version can't
 * do that, and everything else works as before.
 */
class Gateway(
    private val store: Store,
    private val files: AppFiles,
    private val executor: ToolExecutor,
    private val clock: Clock,
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "") },
    private val isLocked: () -> Boolean = { false },
    private val outside: Outside? = null,
    /** For a gateway without [outside] that must know the same blocks as one with it, such as the trial of an install. */
    known: Catalog? = null,
) {
    init {
        // One catalog only, or the gateway and what is outside it could disagree about what an app may ask for.
        require(known == null || outside == null) { "The catalog comes from outside. Give only one." }
    }

    /** The blocks this gateway knows. Every screen and check of the app reads this one, so none can say something else. */
    val catalog: Catalog = known ?: outside?.catalog ?: Catalog.standard
    private val rights = Rights(store, clock, catalog, outside?.asker)
    private val notifications = Notifications(store, clock, newId, outside)
    private val screens = Screens(store, clock, newId, outside, rights, notifications)

    /**
     * Waiting changes live only in memory, so an unconfirmed change can never outlive the app process.
     * Entries are only read or changed inside a store transaction. [remove] is the exception, and there the app is
     * already gone, so nothing can be saved in between.
     */
    private val waiting = ConcurrentHashMap<String, PendingChange>()
    private val toolLock = Mutex()

    /**
     * When the assistant tried to save an item that exists already. These count like saved changes. Otherwise an
     * assistant without read access could try out what is saved, without limit. Only used inside a store transaction.
     */
    private val duplicates = CopyOnWriteArrayList<Long>()

    /**
     * How often each kind of access was turned off, by app. A tool that ran across such a moment is
     * treated as not allowed, even if access is on again. Only used inside a store transaction.
     */
    private val timesOff = ConcurrentHashMap<String, TimesOff>()

    private data class TimesOff(val read: Int = 0, val change: Int = 0)

    /** The ids of apps that were removed since the process started, for the tools that are still running. */
    private val removed = MutableStateFlow<Set<String>>(emptySet())

    /**
     * When the assistant's last change was saved, if it went with a removed app. Only for the words when no older
     * change is left. [Receipt.beforeRemoved] protects those, also after a restart.
     */
    @Volatile private var lastRemovedAt: Long? = null

    private val _version = MutableStateFlow(0)
    /** Goes up whenever apps, access or saved data change. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** How often each app's data was changed by anything but its own open screen. */
    private val changesElsewhere = MutableStateFlow<Map<String, Int>>(emptyMap())

    // Installing

    /** @param arrival how this version came to the phone. Only for the words of the question about its own addresses. */
    suspend fun install(pkg: VerifiedPackage, arrival: Arrival = Arrival.FILE): InstalledApp {
        // Whoever read the package checked it against a catalog of their own. This gateway's is the one that counts.
        val manifest = Manifest.parse(pkg.manifestText, catalog)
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
            if (current != null && !current.agreedTo(manifest)) tx.setAccess(app.appId, AssistantAccess())
            rights.installed(tx, app, before = current?.manifestOrNull(), now = manifest, arrival, update = current != null)
            app
        }
        files.deleteOtherRevisions(installed.appId, installed.revision)
        changed()
        return installed
    }

    /**
     * True when [update] asks for nothing new. An old description that can't be read any more, because the rules became
     * stricter, counts as different. Otherwise the app could never be repaired by an update.
     */
    private fun InstalledApp.agreedTo(update: Manifest) = manifestOrNull()?.asksForSameAs(update) == true

    private fun codes(saved: Snapshot?) = saved?.let { CODES.findAll(it.data.toString()).count() } ?: 0

    private fun InstalledApp.manifestOrNull() = try {
        Manifest.parse(manifestText, catalog)
    } catch (_: Refusal) {
        null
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

    // Removing

    /**
     * Removes an app with everything that is saved about it. For the person only, and it can't be undone.
     *
     * One transaction decides, so all of it is gone or none of it. The files go after that, because nothing can
     * reach them any more. If the process ends in between, [deleteLeftFiles] deletes them later. The app's id is never
     * used again, so whatever still knows it, such as an open page, finds nothing and can't write.
     */
    suspend fun remove(appId: String) = withContext(NonCancellable) {
        val (app, last) = store.transaction { tx ->
            (tx.requireApp(appId) to tx.lastRequested()).also { tx.deleteApp(appId) }
        }
        removed.update { it + appId }
        if (last?.appId == appId) lastRemovedAt = last.savedAt
        for (change in waiting.values.filter { it.appId == appId }) {
            val saved = change.blockedBy?.takeIf { it.code == RefusalCode.CHANGE_ALREADY_SAVED }
            waiting[change.changeId] = change.copy(
                changes = emptyList(), preview = emptyList(), conflict = null, blockedBy = saved ?: wasRemoved(app.name),
            )
        }
        timesOff.remove(appId)
        // Its grants, kept answers, log and notifications went in the same transaction. What runs or waits goes now.
        screens.removed(appId)
        rights.removed(appId)
        notifications.removed(appId)
        changed()
        try {
            deleteLeftFiles()
        } catch (_: Exception) {
            // The app is gone all the same, and the next start tries again.
        }
    }

    /** Deletes the files of apps that aren't installed, such as those that a stopped removal or installation left. */
    suspend fun deleteLeftFiles() {
        // An installation writes its files inside a transaction too, so they are never taken for left ones.
        store.transaction { tx -> files.keepOnly(tx.apps().map { it.appId }.toSet()) }
    }

    /** Runs [block], but ends it as soon as [app] is removed. */
    private suspend fun <T> whileInstalled(app: InstalledApp, block: suspend () -> T): T = coroutineScope {
        val removal = launch {
            removed.first { app.appId in it }
            throw wasRemoved(app.name)
        }
        try {
            block()
        } finally {
            removal.cancel()
        }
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
        store.transaction { it.updateAccess(appId, update = update) }
        changed()
    }

    /** @param decided a yes or no to changes, also if it changes nothing. A switch for reading is neither. */
    private suspend fun Transaction.updateAccess(
        appId: String, decided: Boolean = false, update: (AssistantAccess) -> AssistantAccess,
    ) {
        requireApp(appId)
        val before = access(appId)
        val access = update(before)
        setAccess(appId, access, decided || access.change != before.change)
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

    /** Apps where an upgrade turned changes by the assistant off, and the person has not decided since. */
    suspend fun changesTurnedOff(): List<InstalledApp> = store.read { tx ->
        val ids = tx.changesTurnedOff().toSet()
        tx.apps().filter { it.appId in ids }
    }

    /**
     * The person's answer for the apps in [appIds], as they were shown. An app that was decided on elsewhere
     * in the meantime keeps that decision.
     */
    suspend fun answerAboutChanges(appIds: List<String>, allow: Boolean) {
        store.transaction { tx ->
            for (id in tx.changesTurnedOff().filter { it in appIds }) {
                tx.updateAccess(id, decided = true) { it.copy(change = allow) }
            }
        }
        changed()
    }

    // Mini-app screens

    /** Opens a session for the visible screen, where the person's own saves happen immediately. */
    suspend fun openScreen(appId: String): AppSession {
        val app = app(appId)
        val scope = AppScope(app, Manifest.parse(app.manifestText, catalog), forAssistant = false)
        val writer = SavingWriter(
            scope, newId, clock, store,
            save = { tx, change ->
                tx.save(app, scope.manifest, newId(), Actor.TOUCH, tool = null, changes = listOf(change))
            },
            saved = ::changed,
        )
        // Only this app's changes, because an app must not notice when another one is used.
        val changes = changesElsewhere.map { it[appId] ?: 0 }.distinctUntilChanged().drop(1).map { }
        if (outside != null && !store.read { it.facts(appId).opened }) store.transaction { tx ->
            tx.requireApp(appId)
            tx.putFacts(appId, tx.facts(appId).copy(opened = true))
        }
        return AppSession(scope, RecordReader(scope, store.readOnly), writer, changes, screens.open(scope))
    }

    /**
     * Opens a session for a page that only draws the app's tile. It reads the app's saved items and nothing else:
     * it can't save, use a block, read an address or schedule a notification.
     */
    suspend fun openTile(appId: String): AppSession {
        val app = app(appId)
        val scope = AppScope(app, Manifest.parse(app.manifestText, catalog), forAssistant = false)
        return AppSession(scope, RecordReader(scope, store.readOnly), writer = null)
    }

    /**
     * Opens a session for one press of a button on the app's widget. The app's own code decides what the press
     * changes, and that is only collected: [savePress] saves it, all or nothing. Like [openTile] it reaches nothing
     * outside the app's saved items.
     *
     * Only for a press by the person. The caller must know that it was one, never the page.
     */
    suspend fun openPress(appId: String): AppSession {
        val app = app(appId)
        val scope = AppScope(app, Manifest.parse(app.manifestText, catalog), forAssistant = false)
        return AppSession(
            scope, RecordReader(scope, store.readOnly),
            StagingWriter(scope, newId, clock, store.readOnly, byPerson = true),
        )
    }

    /**
     * Saves what a press collected, as one change by the person that Activity can undo. The session can only read
     * afterwards, whatever came of it.
     *
     * Once started it goes through to the end, so that the answer is never "not saved" for something that was.
     *
     * @return false if the press changed nothing.
     */
    suspend fun savePress(session: AppSession): Boolean = withContext(NonCancellable) {
        val writer = session.writer as? StagingWriter ?: refuse(RefusalCode.TOOL_READ_ONLY, "This is not a press.")
        val changes = writer.take()
        if (changes.isEmpty()) return@withContext false
        store.transaction { tx ->
            session.requireLive(tx)
            val app = session.app
            tx.save(app, Manifest.parse(app.manifestText, catalog), newId(), Actor.TOUCH, tool = null, changes = changes)
        }
        // The app may still be open behind the phone's home screen, and has to read again.
        changedElsewhere(session.app.appId)
        changed()
        true
    }

    /**
     * Differs after every save and undo in this app, whoever made it. A picture of the app's tile is true only as
     * long as this stays the same. It says nothing about what is saved.
     */
    suspend fun tileStamp(appId: String): String = store.read { tx ->
        tx.requireApp(appId)
        tx.recordStamp(appId)
    }

    // Blocks, own addresses and notifications: what the person sees and decides

    /** Everything the access screen of one app shows. It never asks. */
    suspend fun appAccess(appId: String): AppAccess = store.read { tx ->
        val app = tx.requireApp(appId)
        AppAccess(rights.list(tx, appId, Manifest.parse(app.manifestText, catalog)), tx.facts(appId), tx.requestLog(appId))
    }

    /**
     * The person's switch for one block of one app, or for its own addresses as the block [Grant.WEB]. Off takes
     * effect at the next call, and ends a running watch at once.
     *
     * Turning on what would bring private data and an own address together is refused with
     * [RefusalCode.ACCESS_OFF], until [answerAboutSending] was called with [Sending.BOTH].
     *
     * @param operations for health, the types that are on. Null means all the app asks for.
     * @param choice for location: `approximate` or `precise`.
     * @param sendPrivate the question from [sendingQuestion] that the person was shown for this switch and said yes
     * to. The yes counts for exactly that question. If the app was updated or holds more private data since, the
     * switch is refused with [RefusalCode.ACCESS_OFF] and nothing changes: get the question again and show it.
     * @param shown the question from [switchQuestion] that the person said yes to for this switch. If the app was
     * updated since, the switch is refused the same way.
     */
    suspend fun setBlockAccess(
        appId: String, block: String, on: Boolean, operations: Set<String>? = null, choice: String? = null,
        sendPrivate: Question.SendPrivate? = null, shown: Question? = null,
    ) {
        var choiceChanged = false
        val app = store.transaction { tx ->
            tx.requireApp(appId).also {
                val before = rights.switch(
                    tx, it, Manifest.parse(it.manifestText, catalog), block, on, operations, choice, sendPrivate, shown,
                )
                choiceChanged = choice != null && before != null && before.choice != choice
            }
        }
        // Off ends everything of the block. Other types or another choice end what keeps sending, which was started
        // for the old ones: a precise watch must not go on after the person chose approximate.
        if (!on || operations != null || choiceChanged) {
            val title = catalog.block(block)?.title ?: "its own address"
            screens.switched(appId, block, off = !on, accessOff(app.name, title))
        }
        changed()
    }

    /**
     * The question that the access screen shows before it turns this switch on: the very one the app's page would
     * get at its first call, for what the switch adds. So a yes there agrees to the same words. Null when the switch
     * adds nothing to what is allowed. Hand it back to [setBlockAccess] as `shown` after a yes.
     *
     * @param operations those that are on afterwards. Null means all the app asks for.
     */
    suspend fun switchQuestion(appId: String, block: String, operations: Set<String>? = null): Question? =
        store.read { tx ->
            val app = tx.requireApp(appId)
            rights.switchQuestion(tx, app, Manifest.parse(app.manifestText, catalog), block, operations)
        }

    /**
     * The question about private data and an own address that stands before this switch, or null when the switch can
     * just go on. The access screen shows it, and hands it back to [setBlockAccess] as `sendPrivate` after a yes.
     */
    suspend fun sendingQuestion(appId: String, block: String, operations: Set<String>? = null): Question.SendPrivate? =
        store.read { tx ->
            val app = tx.requireApp(appId)
            rights.sendingQuestion(tx, app, Manifest.parse(app.manifestText, catalog), block, operations)
        }

    /**
     * The person's answer to the question about private data and an own address, from the access screen. With
     * [Sending.APART], the address of an app that has held private data goes off.
     *
     * @param question for [Sending.BOTH]: the question from [sendingQuestion] for `web` that the person said yes to.
     * The yes covers what it named and nothing that came later. If it is not the question that stands now, this is
     * refused with [RefusalCode.ACCESS_OFF] and nothing changes.
     */
    suspend fun answerAboutSending(appId: String, sending: Sending, question: Question.SendPrivate? = null) {
        store.transaction { tx ->
            val app = tx.requireApp(appId)
            rights.answerAboutSending(tx, app, sending, question, app.manifestOrNull()?.webAddresses.orEmpty())
        }
        changed()
    }

    /** The person's switch for the notifications of one app. */
    suspend fun setNotifications(appId: String, on: Boolean) {
        notifications.switch(appId, on)
        changed()
    }

    /**
     * An alarm for a notification has fired. The saved rows decide whether anything is shown, and the next alarm of
     * a repeating one is set from here. Call this for every alarm, and show nothing any other way.
     */
    suspend fun notificationDue(appId: String, id: String) = notifications.due(appId, id)

    /**
     * Sets every alarm again from the saved rows. Call it after the phone restarted, after the platform was updated
     * and after the time or the time zone changed.
     */
    suspend fun setNotificationsAgain() = notifications.setAgain()

    /** Everything that is scheduled, in every app. */
    suspend fun scheduledNotifications(): List<AppNotification> = store.read { it.notifications(null) }

    // Assistants and private data

    /**
     * True for an app that the older assistant, whose answers leave the phone, must not see at all: one that has
     * held private data, or that asks for a private block and so may hold some at any moment. Its door answers for
     * such an app as if it were not installed. There is no switch for this.
     */
    suspend fun hiddenFromOutsideAssistant(appId: String): Boolean = store.read { it.hiddenFromOutside(appId) }

    /**
     * True for an app that holds text that someone outside the phone wrote: it can get such text now, or a version
     * of it could. Whatever an assistant is given from it is data from outside. An app whose description can't be
     * read counts too.
     */
    suspend fun holdsOutsideText(appId: String): Boolean = store.read { it.holdsOutsideText(appId) }

    private suspend fun ReadTransaction.holdsOutsideText(appId: String): Boolean {
        val app = app(appId) ?: return true
        return facts(appId).heldOutsideText || app.manifestOrNull()?.holdsOutsideText(catalog) != false
    }

    private suspend fun ReadTransaction.hiddenFromOutside(appId: String): Boolean {
        val app = app(appId) ?: return true
        // An app whose description can't be read is hidden too, because nobody can tell what it asks for.
        return facts(appId).privateKinds.isNotEmpty() || app.manifestOrNull()?.isPrivate(catalog) != false
    }

    /**
     * The assistant has forgotten what it read, so what it changes from now on carries no private data. Until this is
     * called, what it read stays noted in the store, also across a restart of the process.
     */
    suspend fun assistantConversationEnded() {
        store.transaction { it.setCarried(emptySet()) }
    }

    /**
     * Remembers that an assistant can now hold what this app has read: the private data of every app it read in
     * this conversation, as the kinds of the mark. Whatever app it changes after that gets the mark too, because the
     * platform can't follow a value once an assistant holds it.
     */
    private suspend fun Transaction.noteRead(appId: String) {
        if (!access(appId).read) return
        // That it read text from outside is carried too, under a name that no kind of private data can have.
        val kinds = facts(appId).privateKinds + if (holdsOutsideText(appId)) setOf(CARRIED_OUTSIDE_TEXT) else emptySet()
        val before = carried()
        if (!before.containsAll(kinds)) setCarried(before + kinds)
    }

    /**
     * True when the app can send what is saved in it to an address of its own. A description that can't be read any
     * more is looked at as plain JSON, so that it can't hide one.
     */
    private fun InstalledApp.declaresAddress(): Boolean {
        manifestOrNull()?.let { return it.webAddresses.isNotEmpty() }
        val access = SafeJson.parseObject(manifestText, manifestText.length)?.get("access") as? JsonArray
        return access.orEmpty().any { (it as? JsonObject)?.get("capability").textOrNull() == Manifest.WEB }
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
        val manifest = Manifest.parse(app.manifestText, catalog)
        val basic = manifest.basicTools.find { it.tool.name == toolName }
        val tool = basic?.tool ?: manifest.tool(toolName)
            ?: refuse(RefusalCode.TOOL_NOT_FOUND, "${app.name} has no tool called $toolName.")
        val needsRead = tool.readOnly || basic?.needsRead == true
        var fromOutside = true
        val offBefore = store.transaction {
            it.requireToolAccess(app, tool, needsRead)
            fromOutside = it.holdsOutsideText(appId)
            if (!tool.readOnly) {
                if (manifest.webAddresses.isNotEmpty()) throw neverChangedByAssistant(app.name)
                requireUnlocked()
            }
            // Before the tool runs, because its answer, its error and its refusals can all hold what is saved.
            it.noteRead(appId)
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
            if (basic != null) basic.run(session, arguments) else whileInstalled(app) {
                toolLock.withLock {
                    withTimeout(TOOL_TIMEOUT_MILLIS) {
                        ToolOutcome.Completed(executor.execute(ToolCall(session, tool, arguments, newId())))
                    }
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
        }.let { if (fromOutside) it.copy(result = markedFromOutside(it.result), fromOutside = true) else it }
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
        // An assistant reads a hidden character as a code. Written back, the code would take the place of the character.
        if (changes.any { change -> codes(change.after) > codes(change.before) }) refuse(
            RefusalCode.INVALID_INPUT,
            "A text holds a code such as ⟦U+200B⟧. That only stands for a character that can't be seen, so leave it out. Nothing was saved.",
        )
        return store.transaction { tx ->
            // Access may have been turned off, or the app updated, while the tool ran.
            tx.requireToolAccess(app, tool, needsRead)
            // Once more, because the app may have got the mark while the tool ran.
            tx.noteRead(appId)
            if (!tool.readOnly) requireUnlocked()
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
                carries = tx.carried(),
                conflict = tx.findDuplicate(app.appId, manifest.dataTypes, changes)?.reason,
            )
            waiting[change.changeId] = change
            // Never the new one, also when others came at the same moment.
            while (waiting.size > MAX_WAITING) {
                waiting.remove(waiting.values.filter { it !== change }.minBy { it.expiresAt }.changeId)
            }
            ToolOutcome.NeedsConfirmation(change)
        }
    }

    /**
     * Saves a waiting change. Confirming again returns the first receipt and saves nothing more.
     *
     * Saving uses up the waiting entry, and entries are never stored or recreated, so a second save is
     * impossible even after the receipt has been dropped from the history.
     *
     * @param requestId names the request to the assistant that this belongs to, when nobody looks at the change
     * before it is saved. Such changes are limited, so that they can't push good history out.
     */
    suspend fun confirm(changeId: String, requestId: String? = null): Receipt {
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
                if (requestId != null) requireUnlocked()
                val manifest = Manifest.parse(app.manifestText, catalog)
                // What is saved in an app with an own address can be sent there, so no assistant writes into one.
                if (manifest.webAddresses.isNotEmpty()) throw neverChangedByAssistant(app.name)
                tx.save(app, manifest, changeId, Actor.ASSISTANT, change.tool, change.changes, requestId).also {
                    // The assistant may have copied what it read elsewhere.
                    val carried = change.carries + tx.carried()
                    rights.mark(tx, app.appId, carried - CARRIED_OUTSIDE_TEXT, outsideText = CARRIED_OUTSIDE_TEXT in carried)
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

    /**
     * The same as [activity], with the changes of one request together. Each group is complete, even when some
     * of its changes are in another app than [appId].
     */
    suspend fun activityByRequest(appId: String? = null): List<List<ReceiptSummary>> = store.read { tx ->
        tx.receiptSummaries(appId, MAX_HISTORY).groupBy { it.requestId ?: it.changeId }.values.map { group ->
            group.first().requestId?.let { id -> tx.receiptsOf(id).asReversed().map { it.summary } } ?: group
        }
    }

    /** What a request changed and nobody has undone, or nothing if it is not known. */
    suspend fun savedBy(requestId: String): List<SavedChanges> = store.read { tx ->
        tx.inWords(tx.receiptsOf(requestId).filter { it.undoneAt == null })
    }

    /** What one change saved. */
    suspend fun savedAs(changeId: String): SavedChanges = store.read { tx ->
        tx.inWords(listOf(tx.receipt(changeId) ?: throw goneFromHistory())).single()
    }

    /**
     * Reverses a saved change completely, together with everything else that its request saved, or refuses and
     * changes nothing.
     */
    suspend fun undo(changeId: String): List<SavedChanges> = undoing { tx ->
        val receipt = tx.receipt(changeId) ?: throw goneFromHistory()
        if (receipt.undoneAt != null) refuse(RefusalCode.UNDO_NOT_POSSIBLE, "This change was already undone.")
        tx.wholeRequest(receipt)
    }

    /** The same for the person who knows only the request, from its notice. */
    suspend fun undoRequest(requestId: String): List<SavedChanges> = undoing { tx ->
        val receipts = tx.receiptsOf(requestId).ifEmpty { throw goneFromHistory() }
        receipts.filter { it.undoneAt == null }.ifEmpty {
            refuse(RefusalCode.UNDO_NOT_POSSIBLE, "This change was already undone.")
        }
    }

    /**
     * Undoes the newest request that is not undone, for the assistant. It never reaches what the person did, and
     * needs change access to every app that the request changed.
     *
     * @param only the request that the person sees in the assistant's notice. If another one is the newest by now,
     * nothing is undone.
     * @param during the request that asks for this. If it has saved something itself, nothing is undone, because the
     * newest request would be this one and "the one before" would be a guess.
     * @param forOutsideAssistant true for the older assistant, whose answers leave the phone. Then a request that
     * changed an app which is hidden from it ([hiddenFromOutsideAssistant]) is not undone, and the refusal is the one
     * for nothing to undo, so it says nothing about that app. Decided in the transaction that would undo: an app that
     * gets its mark a moment before is hidden in time.
     */
    suspend fun undoLastRequest(
        only: String? = null, during: String? = null, forOutsideAssistant: Boolean = false,
    ): List<SavedChanges> = undoing(if (only == null) UndoneBy.ASSISTANT else UndoneBy.NOTICE) { tx ->
        requireUnlocked()
        if (during != null && tx.receiptsOf(during).isNotEmpty()) refuse(
            RefusalCode.UNDO_NOT_POSSIBLE,
            "Nothing was undone, because this request has already saved a change. An undo has to come first. " +
                "The person can ask for it again.",
        )
        val since = clock.wallMillis() - REQUESTED_WITHIN_MILLIS
        if (only != null && tx.undoneSince(UndoneBy.NOTICE, since) >= MAX_NOTICE_UNDOS) refuse(
            RefusalCode.LIMIT_REACHED,
            "Too many undos in a short time. Open Activity to undo more.",
        )
        if (only == null && tx.undoneSince(UndoneBy.ASSISTANT, since) >= MAX_ASSISTANT_UNDOS) refuse(
            RefusalCode.LIMIT_REACHED,
            "The assistant has undone a lot in a short time, so it has to stop. Nothing was undone now. " +
                "The person can undo more in Activity.",
        )
        val lastDay = clock.wallMillis() - UNDO_WITHIN_MILLIS
        val last = tx.lastRequested()?.takeIf { it.savedAt >= lastDay }
        if (last == null) {
            if ((lastRemovedAt ?: 0) >= lastDay) throw lastWasRemoved()
            throw nothingToUndo()
        }
        // Before anything else is said about this request. An undo changes the app again and answers with what it
        // brought back, so for a hidden app it stays with the person, in Activity.
        if (forOutsideAssistant && tx.wholeRequest(last).any { tx.hiddenFromOutside(it.appId) }) throw nothingToUndo()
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

    private fun requireUnlocked() {
        if (isLocked()) refuse(RefusalCode.PHONE_LOCKED, "The phone is locked, so nothing was changed.")
    }

    private suspend fun ReadTransaction.wholeRequest(receipt: Receipt): List<Receipt> =
        receipt.requestId?.let { id -> receiptsOf(id).filter { it.undoneAt == null } } ?: listOf(receipt)

    /**
     * @param by who undoes, when it is not the person in Activity or with the request in hand. What an undo brings
     * back is saved in the app again, and an app with an address of its own can send it on. So an assistant undoes
     * nothing there, by itself or through its notice.
     */
    private suspend fun undoing(
        by: UndoneBy? = null, find: suspend (ReadTransaction) -> List<Receipt>,
    ): List<SavedChanges> {
        val undone = store.transaction { tx ->
            val receipts = find(tx)
            if (by != null) for (appId in receipts.map { it.appId }.distinct()) {
                val app = tx.app(appId) ?: continue
                if (app.declaresAddress()) refuse(
                    RefusalCode.UNDO_NOT_POSSIBLE,
                    "Nothing was undone. ${visibleText(app.name)} can send what is saved in it to an address of its own, " +
                        "so a change there can only be undone in Activity.",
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
            if (by != null) for (appId in receipts.map { it.appId }.distinct()) tx.noteRead(appId)
            // Read back and not worked out, so that it is what is really saved.
            tx.inWords(receipts).map { app ->
                val items = receipts.filter { it.appId == app.appId }.flatMap { it.changes }.distinctBy { it.recordId }
                app.copy(now = items.map { ItemNow(visibleText(it.typeTitle), tx.record(app.appId, it.recordId)?.data) })
            }
        }
        for (app in undone) changedElsewhere(app.appId)
        changed()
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
                    RefusalCode.UNDO_NOT_POSSIBLE, message(name),
                    // A name from an app that holds outside text would reach the model outside any marked result.
                    forAssistant = if (mayRead && !holdsOutsideText(appId)) message(name) else message(""),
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
                        appId, change.recordId, change.type, newest + 1,
                        before.data, before.createdAt, updatedAt = now,
                    ),
                )
            }
        }
        findDuplicate(appId, types, whole.map { (change) -> change.reversed() })?.let {
            throw Refusal(
                RefusalCode.UNDO_NOT_POSSIBLE, "This can't be undone. ${it.reason}",
                forAssistant = if (mayRead) "This can't be undone. ${it.reason}" else "This can't be undone.",
            )
        }
        requireRoom(appId, app.name, usageBefore)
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
            SavedChanges(appId, app.name, ofApp.flatMap { it.changes }.map { it.saved(types) }, fromOutside = holdsOutsideText(appId))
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
        requestId: String? = null,
    ): Receipt {
        val now = clock.wallMillis()
        val receipt = Receipt(changeId, app.appId, app.name, actor, tool, changes, savedAt = now, requestId = requestId)
        // Before anything that depends on saved data, so that past the limit every answer is the same.
        if (requestId != null) requireCalm(requestId, receipt)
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
        findDuplicate(app.appId, manifest.dataTypes, changes)?.let {
            if (requestId != null) duplicates += now
            throw it.refusal(mayRead = access(app.appId).read)
        }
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

    /** Past these limits the assistant has to stop. A person's own changes don't count and are not limited. */
    private suspend fun ReadTransaction.requireCalm(requestId: String, receipt: Receipt) {
        require(REQUEST_ID.matches(requestId)) { "Not a request id" }
        if (receipt.sizeBytes > MAX_REQUESTED_BYTES) refuse(
            RefusalCode.LIMIT_REACHED,
            "This change is too large for the assistant to save at once. Nothing was saved.",
        )
        val since = receipt.savedAt - REQUESTED_WITHIN_MILLIS
        val recent = requestedSince(since)
        duplicates.removeAll { it < since }
        val kinds = requestedKindsSince(since) + receipt.changes.map { it.kind }
        val tooMany = recent.count + duplicates.size >= MAX_REQUESTED || kinds.size > MAX_REQUESTED_ITEMS ||
            kinds.count { it == ChangeKind.DELETE } > MAX_REQUESTED_DELETIONS
        if (tooMany || recent.bytes + receipt.sizeBytes > MAX_REQUESTED_BYTES) refuse(
            RefusalCode.LIMIT_REACHED,
            "The assistant has changed a lot in a short time, so it has to stop. This change was not saved. " +
                "It can go on in a few minutes.",
        )
        // Otherwise one request could grow for ever, until undoing it fails or reverses far too much.
        if ((receiptsOf(requestId).firstOrNull()?.savedAt ?: since) < since) refuse(
            RefusalCode.LIMIT_REACHED,
            "This request has taken too long. This change was not saved.",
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

        // For what the assistant saves without anyone looking, in all apps together.
        const val MAX_REQUESTED = 20
        const val MAX_REQUESTED_ITEMS = 100
        const val MAX_REQUESTED_DELETIONS = 40

        /** Requests that the assistant can undo in the same time, because an undo can't be undone. */
        const val MAX_ASSISTANT_UNDOS = 5

        /**
         * The same for Undo in the assistant's own notice. It is meant for the person, but the platform has only that
         * app's word for it. Undo in the platform itself, in Activity and in its notification, is not limited.
         */
        const val MAX_NOTICE_UNDOS = 10
        internal const val MAX_REQUESTED_BYTES = 512L * 1024
        const val REQUESTED_WITHIN_MILLIS = 600_000L
        private val REQUEST_ID = Regex("[A-Za-z0-9-]{8,64}")

        /** After that, "undo that" more likely means something else. The person can still use the history. */
        const val UNDO_WITHIN_MILLIS = 24 * 3_600_000L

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

private fun neverChangedByAssistant(appName: String) = Refusal(
    RefusalCode.ASSISTANT_CHANGE_OFF,
    "The assistant can't change $appName, because this app can send what is saved in it to an address of its own. " +
        "It can still read it.",
)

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

private fun wasRemoved(appName: String) =
    Refusal(RefusalCode.APP_NOT_FOUND, "$appName was removed. Nothing was saved.")

private fun alreadySaved() = Refusal(RefusalCode.CHANGE_ALREADY_SAVED, "This change was already saved.")
