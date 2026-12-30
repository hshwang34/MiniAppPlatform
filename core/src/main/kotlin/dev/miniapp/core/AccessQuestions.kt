package dev.miniapp.core

import dev.miniapp.catalog.Block
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Ends a call that waits for a question when its screen is hidden or left. Nobody answered, so nothing is saved. */
internal class ScreenHidden : CancellationException("The screen is not shown any more")

/** Asks the person when an app's page needs something for the first time, and saves the answer. */
internal class AccessQuestions(
    private val store: Store,
    private val clock: Clock,
    private val rules: AccessRules,
    private val asker: Asker?,
) {
    /** One question at a time for each app. */
    private val asking = ConcurrentHashMap<String, Mutex>()

    /** @property first null when only the question about sending is open. */
    private class Ask<Q : Question>(val first: Q?)

    /**
     * Asks the person about a block, unless that was settled while this waited for its turn. Returns when the
     * operation is allowed, and refuses when it is not. Only the call that needs the answer waits here.
     *
     * @param visible throws when the app's screen is not shown. Checked right before each question.
     */
    suspend fun decideBlock(scope: AppScope, block: Block, operation: String, visible: () -> Unit) =
        oneAtATime(scope.app.appId) {
            val app = scope.app
            val addresses = scope.manifest.webAddresses
            val ask = store.read { tx ->
                scope.requireOpen(tx)
                when (rules.useOfBlock(tx, app.appId, block, operation, addresses)) {
                    Use.ALLOWED -> null
                    Use.OFF -> throw accessOff(app.name, block.title)
                    Use.ASK -> {
                        val asked = scope.manifest.block(block.name) ?: throw notDeclared(app.name, block.name)
                        val before = rules.grant(tx, app.appId, block)?.asked.orEmpty()
                        // The operation was asked about, so only its sending is open.
                        if (operation in before) Ask(null) else Ask(
                            rules.useBlock(app, scope.manifest, block, asked, rules.privateOf(tx, app.appId)) {
                                it !in before
                            },
                        )
                    }
                }
            } ?: return@oneAtATime
            val first = ask.first
            settle(
                first,
                visible,
                second = { answer ->
                    val ticked = if (first == null) emptySet() else ticked(first, answer)
                    if (!block.isPrivate || first != null && ticked.isEmpty()) null else store.read { tx ->
                        val facts = tx.facts(app.appId)
                        // Before anything of it can be read: what the yes would add to what the app holds.
                        val kinds = facts.privateKinds + block.kinds(ticked) +
                            if (first == null) setOf(block.kind(operation)) else emptySet()
                        if (!rules.addressAllowed(tx, app.appId) || facts.covers(kinds, addresses)) null
                        else Question.SendPrivate(app, addresses, kinds, readsNow = true, facts.covered(addresses))
                    }
                },
                save = { answer, sending, shown -> saveBlock(app, block, first, answer, sending, shown, addresses) },
            )
            store.read { tx ->
                val use = rules.useOfBlock(tx, app.appId, block, operation, addresses)
                if (use != Use.ALLOWED) throw accessOff(app.name, block.title)
            }
        }

    /** The same for the app's own addresses. */
    suspend fun decideWeb(scope: AppScope, visible: () -> Unit) = oneAtATime(scope.app.appId) {
        val app = scope.app
        val addresses = scope.manifest.webAddresses
        val ask = store.read { tx ->
            scope.requireOpen(tx)
            when (rules.useOfWeb(tx, app.appId, addresses)) {
                Use.ALLOWED -> null
                Use.OFF -> throw accessOff(app.name, OWN_ADDRESS)
                Use.ASK ->
                    if (rules.webGrant(tx, app.appId) != null) Ask(null)
                    else Ask(rules.useAddress(tx, app, scope.manifest))
            }
        } ?: return@oneAtATime
        settle(
            ask.first,
            visible,
            second = { _ ->
                store.read { tx ->
                    val facts = tx.facts(app.appId)
                    if (facts.together(facts.privateKinds, addresses) == Use.ALLOWED) null else Question.SendPrivate(
                        app,
                        addresses,
                        facts.privateKinds,
                        rules.readsNow(tx, app.appId),
                        facts.covered(addresses),
                    )
                }
            },
            save = { answer, sending, shown -> saveWeb(app, ask.first != null, answer, sending, shown, addresses) },
        )
        store.read { tx ->
            if (rules.useOfWeb(tx, app.appId, addresses) != Use.ALLOWED) throw accessOff(app.name, OWN_ADDRESS)
        }
    }

    private suspend fun oneAtATime(appId: String, ask: suspend () -> Unit) =
        asking.getOrPut(appId) { Mutex() }.withLock { ask() }

    /**
     * Asks [first] and, when that was allowed and brings private data and an own address together, the question about
     * sending. A question that the person closed, or that ended because the page was loaded again, is saved as its
     * "no", so that an app can't bring it back by loading its page again. A question that went away because the
     * screen was hidden or left was not answered, and nothing is saved.
     */
    private suspend fun settle(
        first: Question?,
        visible: () -> Unit,
        second: suspend (Answer) -> Question.SendPrivate?,
        save: suspend (Answer, Sending?, Question.SendPrivate?) -> Unit,
    ) {
        val asker = asker ?: refuse(RefusalCode.PHONE_UNSUPPORTED, "This version of MiniApps can't ask for that.")
        var answer = if (first == null) Answer(allowed = true) else Answer.NOT_NOW
        var sending: Sending? = null
        // The question about sending as the person saw it. A yes is saved for that, and for nothing else.
        var shown: Question.SendPrivate? = null
        // Which question is on the screen: 1 or 2, or 0 for none.
        var open = 0
        try {
            if (first != null) {
                visible()
                open = 1
                answer = asker.ask(first)
                open = 0
            }
            val next = if (answer.allowed) second(answer) else null
            if (next != null) {
                visible()
                shown = next
                open = 2
                sending = if (asker.ask(next).allowed) Sending.BOTH else Sending.APART
                open = 0
            }
        } catch (e: CancellationException) {
            // Closed without an answer: "Not now" for the first question, "Keep them apart" for the second.
            if (e !is ScreenHidden && open != 0) {
                val closed = if (open == 1) Answer.NOT_NOW else answer
                withContext(NonCancellable) {
                    try {
                        save(closed, if (open == 2) Sending.APART else null, shown)
                    } catch (_: Refusal) {
                        // The app is gone or was updated, so there is nothing to keep.
                    }
                }
            }
            throw e
        }
        // The person answered. Whatever ends the call now, the answer is kept.
        withContext(NonCancellable) { save(answer, sending, shown) }
    }

    private fun ticked(question: Question.UseBlock, answer: Answer): Set<String> {
        val asked = question.operations.map { it.name }.toSet()
        return if (answer.allowed) asked intersect (answer.operations ?: asked) else emptySet()
    }

    /**
     * @param first the question that was answered, or null when only the one about sending was asked.
     * @param sending the answer about sending, or null when that was not asked.
     */
    private suspend fun saveBlock(
        app: InstalledApp,
        block: Block,
        first: Question.UseBlock?,
        answer: Answer,
        sending: Sending?,
        shown: Question.SendPrivate?,
        addresses: List<String>,
    ) = store.transaction { tx ->
        tx.requireRevision(app.appId, app.revision)
        val now = clock.wallMillis()
        val before = tx.facts(app.appId)
        val grant = rules.grant(tx, app.appId, block)
        val keeps = grant?.takeIf { it.state == GrantState.ALLOWED }
        var ticked = if (first == null) emptySet() else ticked(first, answer)
        var facts = before
        val wanted = block.kinds(keeps?.operations.orEmpty() + ticked)
        // A "no" to the first question brings nothing together, and is saved as it is.
        val adds = first == null || ticked.isNotEmpty()
        if (block.isPrivate && adds && wanted.isNotEmpty() && rules.addressAllowed(tx, app.appId)) {
            val all = before.privateKinds + wanted
            // What the app holds already that no yes covers.
            val holds = before.together(before.privateKinds, addresses) != Use.ALLOWED
            when {
                before.covers(all, addresses) -> {}
                // Nobody answered about sending, because it only became a question meanwhile. Nothing is decided.
                sending == null || shown == null -> return@transaction
                // A yes counts for what the question named. If the app holds more by now, it is asked again.
                sending == Sending.BOTH -> {
                    if (!shown.stands(app, all, addresses)) return@transaction
                    facts = facts.withSending(shown.kinds, addresses)
                }
                // Kept apart. An app that holds private data keeps reading it, so there the address goes off.
                holds -> {
                    tx.turnAddressOff(app.appId, now)
                    facts = facts.keptApart()
                }
                // Otherwise what was allowed before stays as it is, and the new part stays off.
                else -> {
                    ticked = emptySet()
                    if (before.sending != Sending.BOTH) facts = facts.keptApart()
                }
            }
        }
        if (first != null) {
            val operations = keeps?.operations.orEmpty() + ticked
            tx.putGrant(
                Grant(
                    app.appId, block.name,
                    state = if (operations.isEmpty()) GrantState.OFF else GrantState.ALLOWED,
                    operations = operations,
                    asked = grant?.asked.orEmpty() + first.operations.map { it.name },
                    choice = if (ticked.isEmpty()) keeps?.choice else answer.choice ?: keeps?.choice,
                    consent = block.consent,
                    decidedAt = now,
                    kept = grant?.kept,
                    // Each operation counts its days from its own yes.
                    decided = operations.associateWith { type ->
                        if (keeps != null && type in keeps.operations) keeps.decidedAt(type) else now
                    },
                ),
            )
        }
        if (block.isPrivate) facts = facts.copy(privateKinds = facts.privateKinds + block.kinds(ticked))
        if (facts != before) tx.putFacts(app.appId, facts)
    }

    private suspend fun saveWeb(
        app: InstalledApp,
        asked: Boolean,
        answer: Answer,
        sending: Sending?,
        shown: Question.SendPrivate?,
        addresses: List<String>,
    ) = store.transaction { tx ->
        tx.requireRevision(app.appId, app.revision)
        val now = clock.wallMillis()
        val before = tx.facts(app.appId)
        val mixes = before.together(before.privateKinds, addresses) != Use.ALLOWED
        when {
            asked && !answer.allowed -> tx.putGrant(addressGrant(app.appId, on = false, now))
            !mixes -> if (asked) tx.putGrant(addressGrant(app.appId, on = true, now))
            // A yes counts for what the question named. If the app holds more by now, nothing is decided.
            sending == Sending.BOTH -> if (shown != null && shown.stands(app, before.privateKinds, addresses)) {
                if (asked) tx.putGrant(addressGrant(app.appId, on = true, now))
                tx.putFacts(app.appId, before.withSending(shown.kinds, addresses))
            }
            // For an app that has held private data, the address is the newer one and goes off.
            sending == Sending.APART -> {
                tx.putGrant(addressGrant(app.appId, on = false, now))
                tx.putFacts(app.appId, before.keptApart())
            }
            // Nobody answered about sending, so nothing is decided and both are asked again.
            else -> {}
        }
    }

    fun removed(appId: String) {
        asking.remove(appId)
    }
}
