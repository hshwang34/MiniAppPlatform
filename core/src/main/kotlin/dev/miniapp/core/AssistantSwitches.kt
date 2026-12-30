package dev.miniapp.core

import java.util.concurrent.ConcurrentHashMap

/** What the person lets the assistant do with each app: read it, and change it. */
internal class AssistantSwitches(
    private val store: Store,
    private val waiting: WaitingChanges,
    private val versions: Versions,
) {
    /**
     * How often each kind of access was turned off, by app. A tool that ran across such a moment is
     * treated as not allowed, even if access is on again. Only used inside a store transaction.
     */
    private val timesOff = ConcurrentHashMap<String, TimesOff>()

    data class TimesOff(val read: Int = 0, val change: Int = 0)

    fun timesOff(appId: String): TimesOff = timesOff[appId] ?: TimesOff()

    /** Changes access as one step, so two changes at the same time can't undo each other. */
    suspend fun update(appId: String, update: (AssistantAccess) -> AssistantAccess) {
        store.transaction { set(it, appId, update = update) }
        versions.changed()
    }

    /** @param decided a yes or no to changes, also if it changes nothing. A switch for reading is neither. */
    private suspend fun set(
        tx: Transaction,
        appId: String,
        decided: Boolean = false,
        update: (AssistantAccess) -> AssistantAccess,
    ) {
        tx.requireApp(appId)
        val before = tx.access(appId)
        val access = update(before)
        tx.setAccess(appId, access, decided || access.change != before.change)
        val off = timesOff(appId)
        timesOff[appId] = TimesOff(
            read = if (access.read) off.read else off.read + 1,
            change = if (access.change) off.change else off.change + 1,
        )
        if (!access.change) waiting.changesOff(appId)
    }

    suspend fun changesTurnedOff(): List<InstalledApp> = store.read { tx ->
        val ids = tx.changesTurnedOff().toSet()
        tx.apps().filter { it.appId in ids }
    }

    /** An app that was decided on elsewhere in the meantime keeps that decision. */
    suspend fun answerAboutChanges(appIds: List<String>, allow: Boolean) {
        store.transaction { tx ->
            for (id in tx.changesTurnedOff().filter { it in appIds }) {
                set(tx, id, decided = true) { it.copy(change = allow) }
            }
        }
        versions.changed()
    }

    fun removed(appId: String) {
        timesOff.remove(appId)
    }
}
