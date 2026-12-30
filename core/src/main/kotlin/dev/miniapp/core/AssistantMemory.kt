package dev.miniapp.core

import dev.miniapp.catalog.Catalog

/**
 * What an assistant can still know from the apps it read. The platform can't follow a value once an assistant holds
 * it, so whatever app it changes after that counts as one that holds the same.
 */
internal class AssistantMemory(private val store: Store, private val catalog: Catalog) {

    suspend fun holdsOutsideText(tx: ReadTransaction, appId: String): Boolean {
        val app = tx.app(appId) ?: return true
        return tx.facts(appId).heldOutsideText || app.manifestOrNull(catalog)?.holdsOutsideText(catalog) != false
    }

    suspend fun conversationEnded() {
        store.transaction { it.setCarried(emptySet()) }
    }

    /**
     * Remembers that an assistant can now hold what this app has read: the private data of every app it read in
     * this conversation, as the kinds of the mark.
     */
    suspend fun noteRead(tx: Transaction, appId: String) {
        if (!tx.access(appId).read) return
        // That it read text from outside is carried too, under a name that no kind of private data can have.
        val outsideText = if (holdsOutsideText(tx, appId)) setOf(CARRIED_OUTSIDE_TEXT) else emptySet()
        val kinds = tx.facts(appId).privateKinds + outsideText
        val before = tx.carried()
        if (!before.containsAll(kinds)) tx.setCarried(before + kinds)
    }

    /**
     * Marks an app that an assistant has written into, because it may have copied what it read elsewhere. No yes to
     * sending named these kinds, so an address of the app is asked about again before it is read.
     *
     * @param carried what it had read when it proposed the change. What it has read since is added here.
     */
    suspend fun markWritten(tx: Transaction, appId: String, carried: Set<String>) {
        val all = carried + tx.carried()
        val facts = tx.facts(appId)
        // Text from outside is its own mark: it changes how an assistant is told, not what the app may send.
        val next = facts.copy(
            privateKinds = facts.privateKinds + (all - CARRIED_OUTSIDE_TEXT),
            heldOutsideText = facts.heldOutsideText || CARRIED_OUTSIDE_TEXT in all,
        )
        if (next != facts) tx.putFacts(appId, next)
    }
}
