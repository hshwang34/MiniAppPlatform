package dev.miniapp.core

import java.util.concurrent.ConcurrentHashMap

/** The open screens, and what all their calls share. */
internal class Screens(
    val store: Store,
    val clock: Clock,
    val newId: () -> String,
    val outside: Outside?,
    val rules: AccessRules,
    val questions: AccessQuestions,
    val notifications: Notifications,
    val report: Report,
) {
    private val open = ConcurrentHashMap<String, MutableSet<Calls>>()

    fun open(scope: AppScope): Calls =
        Calls(this, scope).also { open.getOrPut(scope.app.appId) { ConcurrentHashMap.newKeySet() }.add(it) }

    fun closed(calls: Calls) {
        open[calls.appId]?.remove(calls)
    }

    fun removed(appId: String) {
        open.remove(appId)?.forEach { it.cancelAll() }
    }

    /**
     * The person changed a block's switch. With [off], everything of the block that waits or keeps sending ends at
     * once. Otherwise only what keeps sending ends, because it was started for other types or another choice. A
     * single call that waits finds out before its answer is handed over.
     */
    fun switched(appId: String, block: String, off: Boolean, why: Refusal) {
        open[appId]?.forEach { it.end(block, alsoWaiting = off, why) }
    }
}
