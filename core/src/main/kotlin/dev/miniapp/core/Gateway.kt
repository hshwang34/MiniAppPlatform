package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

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
    files: AppFiles,
    executor: ToolExecutor,
    clock: Clock,
    newId: () -> String = { UUID.randomUUID().toString().replace("-", "") },
    isLocked: () -> Boolean = { false },
    outside: Outside? = null,
    /** For a gateway without [outside] that must know the same blocks as one with it, such as the trial of an install. */
    known: Catalog? = null,
) {
    init {
        // One catalog only, or the gateway and what is outside it could disagree about what an app may ask for.
        require(known == null || outside == null) { "The catalog comes from outside. Give only one." }
    }

    /** The blocks this gateway knows. Every screen and check of the app reads this one, so none can say something else. */
    val catalog: Catalog = known ?: outside?.catalog ?: Catalog.standard
    private val versions = Versions()
    private val saving = Saving(clock)
    private val rights = Rights(store, clock, catalog, outside?.asker)
    private val notifications = Notifications(store, clock, newId, outside)
    private val screens = Screens(store, clock, newId, outside, rights, notifications)

    private val installs = Installs(store, files, clock, newId, catalog, rights, versions)
    private val tiles = Tiles(store, versions)
    private val sessions = Sessions(store, clock, newId, catalog, screens, saving, versions)

    private val memory = AssistantMemory(store, rights, catalog)
    private val waiting = WaitingChanges(store, clock, newId, isLocked, catalog, saving, memory, versions)
    private val switches = AssistantSwitches(store, waiting, versions)
    private val tools = ToolCalls(store, executor, clock, newId, isLocked, catalog, switches, memory, waiting)
    private val history = History(store, clock, isLocked, catalog, saving, memory, versions)

    /** Goes up whenever apps, access or saved data change. */
    val version: StateFlow<Int> = versions.version

    // Installing

    /** @param arrival how this version came to the phone. Only for the words of the question about its own addresses. */
    suspend fun install(pkg: VerifiedPackage, arrival: Arrival = Arrival.FILE): InstalledApp =
        installs.install(pkg, arrival)

    // Removing

    /**
     * Removes an app with everything that is saved about it. For the person only, and it can't be undone.
     *
     * One transaction decides, so all of it is gone or none of it. The files go after that, because nothing can
     * reach them any more. If the process ends in between, [deleteLeftFiles] deletes them later. The app's id is never
     * used again, so whatever still knows it, such as an open page, finds nothing and can't write.
     */
    suspend fun remove(appId: String) = withContext(NonCancellable) {
        val (app, last) = installs.remove(appId)
        // Whatever is kept of the app outside the store goes now, and what runs or waits for it ends.
        tools.removed(appId)
        history.removed(appId, last)
        waiting.removed(app)
        switches.removed(appId)
        screens.removed(appId)
        rights.removed(appId)
        notifications.removed(appId)
        versions.changed()
        try {
            deleteLeftFiles()
        } catch (_: Exception) {
            // The app is gone all the same, and the next start tries again.
        }
    }

    /** Deletes the files of apps that aren't installed, such as those that a stopped removal or installation left. */
    suspend fun deleteLeftFiles() = installs.deleteLeftFiles()

    suspend fun apps(): List<InstalledApp> = store.read { it.apps() }

    suspend fun app(appId: String): InstalledApp = store.read { it.requireApp(appId) }

    /** The homepage, in order. For the person, who may always know how many items an app has saved. */
    suspend fun board(): List<BoardApp> = tiles.board()

    /** For the person only. The assistant and mini-apps have no way to change the board. */
    suspend fun moveTile(appId: String, to: Int) = tiles.change(appId) { move(it, appId, to) }

    suspend fun resizeTile(appId: String, size: TileSize) = tiles.change(appId) { resize(it, appId, size) }

    // Assistant access

    suspend fun assistantAccess(appId: String): AssistantAccess = store.read { it.access(appId) }

    suspend fun setAssistantAccess(appId: String, access: AssistantAccess) = updateAssistantAccess(appId) { access }

    /** Changes access as one step, so two changes at the same time can't undo each other. */
    suspend fun updateAssistantAccess(appId: String, update: (AssistantAccess) -> AssistantAccess) =
        switches.update(appId, update)

    /** Apps where an upgrade turned changes by the assistant off, and the person has not decided since. */
    suspend fun changesTurnedOff(): List<InstalledApp> = switches.changesTurnedOff()

    /**
     * The person's answer for the apps in [appIds], as they were shown. An app that was decided on elsewhere
     * in the meantime keeps that decision.
     */
    suspend fun answerAboutChanges(appIds: List<String>, allow: Boolean) = switches.answerAboutChanges(appIds, allow)

    // Mini-app screens

    /** Opens a session for the visible screen, where the person's own saves happen immediately. */
    suspend fun openScreen(appId: String): AppSession = sessions.openScreen(appId)

    /**
     * Opens a session for a page that only draws the app's tile. It reads the app's saved items and nothing else:
     * it can't save, use a block, read an address or schedule a notification.
     */
    suspend fun openTile(appId: String): AppSession = sessions.openTile(appId)

    /**
     * Opens a session for one press of a button on the app's widget. The app's own code decides what the press
     * changes, and that is only collected: [savePress] saves it, all or nothing. Like [openTile] it reaches nothing
     * outside the app's saved items.
     *
     * Only for a press by the person. The caller must know that it was one, never the page.
     */
    suspend fun openPress(appId: String): AppSession = sessions.openPress(appId)

    /**
     * Saves what a press collected, as one change by the person that Activity can undo. The session can only read
     * afterwards, whatever came of it.
     *
     * Once started it goes through to the end, so that the answer is never "not saved" for something that was.
     *
     * @return false if the press changed nothing.
     */
    suspend fun savePress(session: AppSession): Boolean = sessions.savePress(session)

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
        versions.changed()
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
            rights.answerAboutSending(tx, app, sending, question, app.manifestOrNull(catalog)?.webAddresses.orEmpty())
        }
        versions.changed()
    }

    /** The person's switch for the notifications of one app. */
    suspend fun setNotifications(appId: String, on: Boolean) {
        notifications.switch(appId, on)
        versions.changed()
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
     * True for an app that holds text that someone outside the phone wrote: it can get such text now, or a version
     * of it could. Whatever an assistant is given from it is data from outside. An app whose description can't be
     * read counts too.
     */
    suspend fun holdsOutsideText(appId: String): Boolean = store.read { memory.holdsOutsideText(it, appId) }

    /**
     * The assistant has forgotten what it read, so what it changes from now on carries no private data. Until this is
     * called, what it read stays noted in the store, also across a restart of the process.
     */
    suspend fun assistantConversationEnded() = memory.conversationEnded()

    // Tools

    /**
     * Runs a tool for the assistant. The platform's own tools run here and never start the app's code.
     *
     * A changing tool only ever produces a proposal, and only when it
     * finishes: after an error, a crash or a time-out its staged changes are dropped with the session.
     */
    suspend fun callTool(appId: String, toolName: String, arguments: JsonObject): ToolOutcome =
        tools.call(appId, toolName, arguments)

    /**
     * Saves a waiting change. Confirming again returns the first receipt and saves nothing more.
     *
     * Saving uses up the waiting entry, and entries are never stored or recreated, so a second save is
     * impossible even after the receipt has been dropped from the history.
     *
     * @param requestId names the request to the assistant that this belongs to, when nobody looks at the change
     * before it is saved. Such changes are limited, so that they can't push good history out.
     */
    suspend fun confirm(changeId: String, requestId: String? = null): Receipt = waiting.confirm(changeId, requestId)

    /** Drops a waiting change. Refused with [RefusalCode.CHANGE_ALREADY_SAVED] if it was saved or is being saved. */
    suspend fun cancel(changeId: String) = waiting.cancel(changeId)

    // Activity

    /** Newest first. One app's list always fits in [MAX_HISTORY], so no other app can push it out. */
    suspend fun activity(appId: String? = null, limit: Int = MAX_HISTORY): List<ReceiptSummary> =
        history.activity(appId, limit)

    /**
     * The same as [activity], with the changes of one request together. Each group is complete, even when some
     * of its changes are in another app than [appId].
     */
    suspend fun activityByRequest(appId: String? = null): List<List<ReceiptSummary>> = history.activityByRequest(appId)

    /** What a request changed and nobody has undone, or nothing if it is not known. */
    suspend fun savedBy(requestId: String): List<SavedChanges> = history.savedBy(requestId)

    /** What one change saved. */
    suspend fun savedAs(changeId: String): SavedChanges = history.savedAs(changeId)

    /**
     * Reverses a saved change completely, together with everything else that its request saved, or refuses and
     * changes nothing.
     */
    suspend fun undo(changeId: String): List<SavedChanges> = history.undo(changeId)

    /** The same for the person who knows only the request, from its notice. */
    suspend fun undoRequest(requestId: String): List<SavedChanges> = history.undoRequest(requestId)

    /**
     * Undoes the newest request that is not undone, for the assistant. It never reaches what the person did, and
     * needs change access to every app that the request changed.
     *
     * @param only the request that the person sees in the assistant's notice. If another one is the newest by now,
     * nothing is undone.
     * @param during the request that asks for this. If it has saved something itself, nothing is undone, because the
     * newest request would be this one and "the one before" would be a guess.
     */
    suspend fun undoLastRequest(only: String? = null, during: String? = null): List<SavedChanges> =
        history.undoLastRequest(only, during)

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

        /** After that, "undo that" more likely means something else. The person can still use the history. */
        const val UNDO_WITHIN_MILLIS = 24 * 3_600_000L
    }
}
