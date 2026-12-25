package dev.miniapp.core

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import dev.miniapp.catalog.Operation
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class GrantState { ALLOWED, OFF }

/**
 * What the person decided about one block for one app. No grant means that nobody was asked. An address of the app's
 * own is the block [WEB], which has no operations.
 *
 * @property operations those the person allowed. For health, the types they ticked.
 * @property asked the operations the person has been asked about. One that an update added is not in it, so it is
 * asked at its first use and the rest stays as it is.
 * @property choice for location: `approximate` or `precise`.
 * @property consent the catalog's number when the person answered. A lower one than the catalog's counts as not asked.
 * @property kept a small value that the phone block chose at its first answer and gets back with every request, such
 * as which source of positions this app uses. The rules never read it.
 */
data class Grant(
    val appId: String,
    val block: String,
    val state: GrantState,
    val operations: Set<String>,
    val asked: Set<String>,
    val choice: String? = null,
    val consent: Int,
    val decidedAt: Long,
    val kept: String? = null,
) {
    companion object {
        const val WEB = "web"

        /** Goes up when the question about an own address changes so much that it must be asked again. */
        const val WEB_CONSENT = 1
    }
}

/** How an app came to this phone. Only [MADE_HERE] means that the person chose its addresses themselves. */
enum class Arrival {
    /** Made in Studio on this phone, and not a remix of someone else's app. */
    MADE_HERE,
    PLAYGROUND,
    FILE,
}

/** The answer to the question about private data and an own address. */
enum class Sending { APART, BOTH }

/**
 * What is kept about an app beside its grants.
 *
 * @property arrival an app that nothing is known about counts as someone else's.
 * @property opened whether the person has opened it. Before that it schedules nothing.
 * @property privateKinds the mark "has held private data": what it could read, such as `health.sleep`. Empty means no
 * mark. Nothing ever takes a kind away. The mark goes only when the app is removed.
 * @property sending null until the person answered that question.
 * @property shownDay the day [shownCount] counts notifications for, by the phone's own calendar.
 */
data class AppFacts(
    val arrival: Arrival = Arrival.FILE,
    val opened: Boolean = false,
    val privateKinds: Set<String> = emptySet(),
    val sending: Sending? = null,
    val notificationsOn: Boolean = true,
    val shownDay: String? = null,
    val shownCount: Int = 0,
)

/** One question of the platform. The words are the platform's. Only [app]'s name and a reason come from the app. */
sealed interface Question {
    val app: InstalledApp

    /**
     * "Let … use …?" for a block of the catalog.
     *
     * @property operations what is asked about now, in the catalog's order. For health, the types to tick.
     * @property days for a block that reads days back: how many days before the person's yes.
     * @property alsoUses the listed services the app uses, for the line that says where the data can go.
     * @property hasOwnAddress then that line stays out, and [SendPrivate] follows on its own.
     */
    data class UseBlock(
        override val app: InstalledApp,
        val block: Block,
        val operations: List<Operation>,
        val reason: String,
        val days: Int?,
        val alsoUses: List<Block>,
        val hasOwnAddress: Boolean,
    ) : Question

    /** @property chosenBySomeoneElse adds "Someone else chose this address." */
    data class UseAddress(
        override val app: InstalledApp,
        val addresses: List<String>,
        val reason: String,
        val chosenBySomeoneElse: Boolean,
    ) : Question

    /**
     * Private data and an own address together. Always asked on its own. [Answer.allowed] means "Allow sending", and
     * anything else "Keep them apart".
     *
     * @property kinds what the app has been able to read, such as `health.sleep`.
     * @property readsNow false when all of that was switched off since. The app may still hold copies.
     */
    data class SendPrivate(
        override val app: InstalledApp,
        val addresses: List<String>,
        val kinds: Set<String>,
        val readsNow: Boolean,
    ) : Question
}

/**
 * @property operations what the person ticked. Null means all that was asked.
 * @property choice for location: `approximate` or `precise`.
 */
data class Answer(val allowed: Boolean, val operations: Set<String>? = null, val choice: String? = null) {
    companion object {
        val NOT_NOW = Answer(allowed = false)
    }
}

/** Shows a question of the platform. Its protections, such as ignoring early touches, belong to whoever draws it. */
fun interface Asker {
    /**
     * Returns when the person has answered. Closing the question is [Answer.NOT_NOW]. The gateway asks one question at
     * a time for an app. When the wait is cancelled, the question must go away.
     */
    suspend fun ask(question: Question): Answer
}

enum class AccessState { ALLOWED, OFF, NOT_ASKED }

/**
 * One line of an app's access screen.
 *
 * @property declared the operations the app asks for.
 * @property operations those it may use now. All of [declared] while [state] is not [AccessState.ALLOWED], as a page
 * is told.
 */
data class BlockAccess(
    val name: String,
    val declared: List<String>,
    val state: AccessState,
    val operations: List<String>,
    val choice: String? = null,
)

/** Everything the access screen of one app shows. */
data class AppAccess(val blocks: List<BlockAccess>, val facts: AppFacts, val log: List<LoggedRequest>)

internal enum class Use { ALLOWED, OFF, ASK }

/** The rules for grants, the questions, the mark for private data and what an update keeps. */
internal class Rights(
    private val store: Store,
    private val clock: Clock,
    val catalog: Catalog,
    private val asker: Asker?,
) {
    /** One question at a time for each app. */
    private val asking = ConcurrentHashMap<String, Mutex>()

    /** A grant counts only while the catalog asks for nothing more than the person agreed to. */
    private fun current(grant: Grant?, consent: Int) = grant?.takeIf { it.consent >= consent }

    suspend fun grant(tx: ReadTransaction, appId: String, block: Block): Grant? =
        current(tx.grant(appId, block.name), block.consent)

    private suspend fun addressAllowed(tx: ReadTransaction, appId: String) =
        current(tx.grant(appId, Grant.WEB), Grant.WEB_CONSENT)?.state == GrantState.ALLOWED

    suspend fun useOfBlock(tx: ReadTransaction, appId: String, block: Block, operation: String): Use {
        val grant = grant(tx, appId, block) ?: return Use.ASK
        return when {
            grant.state == GrantState.OFF -> Use.OFF
            operation !in grant.asked -> Use.ASK
            operation !in grant.operations -> Use.OFF
            // Private data and an own address only work together after the person's yes to exactly that.
            block.isPrivate && addressAllowed(tx, appId) && tx.facts(appId).sending != Sending.BOTH -> Use.OFF
            else -> Use.ALLOWED
        }
    }

    suspend fun useOfWeb(tx: ReadTransaction, appId: String): Use {
        val grant = current(tx.grant(appId, Grant.WEB), Grant.WEB_CONSENT) ?: return Use.ASK
        val facts = tx.facts(appId)
        return when {
            grant.state == GrantState.OFF -> Use.OFF
            // The mark alone decides, also when the private block was switched off since: the app may hold copies.
            facts.privateKinds.isNotEmpty() && facts.sending != Sending.BOTH -> Use.OFF
            else -> Use.ALLOWED
        }
    }

    /** What a page and the access screen are told. It never asks. */
    suspend fun list(tx: ReadTransaction, appId: String, manifest: Manifest): List<BlockAccess> =
        manifest.access.mapNotNull { asked ->
            when (asked.capability) {
                Manifest.WEB -> BlockAccess(Grant.WEB, emptyList(), state(useOfWeb(tx, appId)), emptyList())
                Manifest.BLOCK -> catalog.block(asked.name.orEmpty())?.let { block ->
                    val grant = grant(tx, appId, block)
                    val allowed = asked.operations.filter { useOfBlock(tx, appId, block, it) == Use.ALLOWED }
                    val state = when {
                        grant == null -> AccessState.NOT_ASKED
                        allowed.isEmpty() -> AccessState.OFF
                        else -> AccessState.ALLOWED
                    }
                    BlockAccess(block.name, asked.operations, state, allowed.ifEmpty { asked.operations }, grant?.choice)
                }
                else -> null
            }
        }

    private fun state(use: Use) = when (use) {
        Use.ALLOWED -> AccessState.ALLOWED
        Use.OFF -> AccessState.OFF
        Use.ASK -> AccessState.NOT_ASKED
    }

    // Asking

    /**
     * Asks the person about a block, unless that was settled while this waited for its turn. Returns when the
     * operation is allowed, and refuses when it is not. Only the call that needs the answer waits here.
     */
    suspend fun decideBlock(scope: AppScope, block: Block, operation: String) = oneAtATime(scope.app.appId) {
        val app = scope.app
        val question = store.read { tx ->
            scope.requireOpen(tx)
            when (useOfBlock(tx, app.appId, block, operation)) {
                Use.ALLOWED -> null
                Use.OFF -> throw accessOff(app.name, block.title)
                Use.ASK -> {
                    val asked = scope.manifest.block(block.name) ?: throw notDeclared(app.name, block.name)
                    val before = grant(tx, app.appId, block)?.asked.orEmpty()
                    Question.UseBlock(
                        app, block,
                        operations = block.operations.filter { it.name in asked.operations && it.name !in before },
                        reason = asked.reason,
                        days = if (block.maxDays == null) null else asked.days ?: block.maxDays,
                        alsoUses = scope.manifest.access.mapNotNull { catalog.block(it.name.orEmpty()) }
                            .filter { it.kind == BlockKind.SERVICE },
                        hasOwnAddress = scope.manifest.webAddresses.isNotEmpty(),
                    )
                }
            }
        } ?: return@oneAtATime
        settle(
            question,
            second = { answer ->
                if (!block.isPrivate || ticked(question, answer).isEmpty()) null else store.read { tx ->
                    val facts = tx.facts(app.appId)
                    val mixes = addressAllowed(tx, app.appId) && facts.sending != Sending.BOTH
                    if (!mixes) null else Question.SendPrivate(
                        app, scope.manifest.webAddresses, facts.privateKinds + kinds(block, ticked(question, answer)), readsNow = true,
                    )
                }
            },
            save = { answer, sending -> saveBlock(app, question, answer, sending) },
        )
        store.read { tx ->
            if (useOfBlock(tx, app.appId, block, operation) != Use.ALLOWED) throw accessOff(app.name, block.title)
        }
    }

    /** The same for the app's own addresses. */
    suspend fun decideWeb(scope: AppScope) = oneAtATime(scope.app.appId) {
        val app = scope.app
        val question = store.read { tx ->
            scope.requireOpen(tx)
            when (useOfWeb(tx, app.appId)) {
                Use.ALLOWED -> null
                Use.OFF -> throw accessOff(app.name, OWN_ADDRESS)
                Use.ASK -> Question.UseAddress(
                    app, scope.manifest.webAddresses,
                    reason = scope.manifest.access.find { it.capability == Manifest.WEB }?.reason.orEmpty(),
                    chosenBySomeoneElse = tx.facts(app.appId).arrival != Arrival.MADE_HERE,
                )
            }
        } ?: return@oneAtATime
        settle(
            question,
            second = { _ ->
                store.read { tx ->
                    val facts = tx.facts(app.appId)
                    if (facts.privateKinds.isEmpty() || facts.sending == Sending.BOTH) null
                    else Question.SendPrivate(app, question.addresses, facts.privateKinds, readsNow(tx, app.appId))
                }
            },
            save = { answer, sending -> saveWeb(app, answer, sending) },
        )
        store.read { tx -> if (useOfWeb(tx, app.appId) != Use.ALLOWED) throw accessOff(app.name, OWN_ADDRESS) }
    }

    private suspend fun oneAtATime(appId: String, ask: suspend () -> Unit) =
        asking.getOrPut(appId) { Mutex() }.withLock { ask() }

    /**
     * Asks [first] and, when that was allowed and brings private data and an own address together, the question about
     * sending. The answers are saved also when a question was closed, so that an app can't bring it back by loading
     * its page again.
     */
    private suspend fun settle(
        first: Question,
        second: suspend (Answer) -> Question.SendPrivate?,
        save: suspend (Answer, Sending?) -> Unit,
    ) {
        val asker = asker ?: refuse(RefusalCode.PHONE_UNSUPPORTED, "This version of MiniApps can't ask for that.")
        var answer = Answer.NOT_NOW
        var sending: Sending? = null
        var secondOpen = false
        try {
            answer = asker.ask(first)
            val next = if (answer.allowed) second(answer) else null
            if (next != null) {
                secondOpen = true
                sending = if (asker.ask(next).allowed) Sending.BOTH else Sending.APART
            }
        } catch (e: CancellationException) {
            // Closed without an answer: "Not now" for the first question, "Keep them apart" for the second.
            val apart = if (secondOpen) Sending.APART else null
            withContext(NonCancellable) {
                try {
                    save(answer, apart)
                } catch (_: Refusal) {
                    // The app is gone or was updated, so there is nothing to keep.
                }
            }
            throw e
        }
        save(answer, sending)
    }

    private fun ticked(question: Question.UseBlock, answer: Answer): Set<String> {
        val asked = question.operations.map { it.name }.toSet()
        return if (answer.allowed) asked intersect (answer.operations ?: asked) else emptySet()
    }

    private suspend fun saveBlock(app: InstalledApp, question: Question.UseBlock, answer: Answer, sending: Sending?) =
        store.transaction { tx ->
            tx.requireRevision(app.appId, app.revision)
            val block = question.block
            val before = tx.facts(app.appId)
            var ticked = ticked(question, answer)
            val mixes = block.isPrivate && ticked.isNotEmpty() && addressAllowed(tx, app.appId) &&
                before.sending != Sending.BOTH
            if (mixes && sending != Sending.BOTH) {
                // Kept apart: what was allowed first stays on. An app that has held private data keeps reading it,
                // so there the address goes off.
                if (before.privateKinds.isEmpty()) ticked = emptySet() else turnOff(tx, app.appId, Grant.WEB)
            }
            val grant = grant(tx, app.appId, block)
            val keeps = grant?.takeIf { it.state == GrantState.ALLOWED }
            val operations = keeps?.operations.orEmpty() + ticked
            tx.putGrant(
                Grant(
                    app.appId, block.name,
                    state = if (operations.isEmpty()) GrantState.OFF else GrantState.ALLOWED,
                    operations = operations,
                    asked = grant?.asked.orEmpty() + question.operations.map { it.name },
                    choice = if (ticked.isEmpty()) keeps?.choice else answer.choice ?: keeps?.choice,
                    consent = block.consent,
                    // The days an app may read back count from the first yes.
                    decidedAt = keeps?.decidedAt ?: clock.wallMillis(),
                    kept = grant?.kept,
                ),
            )
            var facts = if (sending != null) before.copy(sending = sending) else before
            if (block.isPrivate) facts = facts.copy(privateKinds = facts.privateKinds + kinds(block, ticked))
            if (facts != before) tx.putFacts(app.appId, facts)
        }

    private suspend fun saveWeb(app: InstalledApp, answer: Answer, sending: Sending?) = store.transaction { tx ->
        tx.requireRevision(app.appId, app.revision)
        val before = tx.facts(app.appId)
        val mixes = before.privateKinds.isNotEmpty() && before.sending != Sending.BOTH
        // For an app that has held private data, the address is the newer one and stays off when they are kept apart.
        val on = answer.allowed && (!mixes || sending == Sending.BOTH)
        tx.putGrant(webGrant(app.appId, on))
        if (sending != null) tx.putFacts(app.appId, before.copy(sending = sending))
    }

    private fun webGrant(appId: String, on: Boolean) = Grant(
        appId, Grant.WEB, if (on) GrantState.ALLOWED else GrantState.OFF, emptySet(), emptySet(),
        consent = Grant.WEB_CONSENT, decidedAt = clock.wallMillis(),
    )

    private suspend fun turnOff(tx: Transaction, appId: String, block: String) {
        val grant = tx.grant(appId, block) ?: return
        tx.putGrant(grant.copy(state = GrantState.OFF, decidedAt = clock.wallMillis()))
    }

    private suspend fun readsNow(tx: ReadTransaction, appId: String) = tx.grants(appId).any { grant ->
        val block = catalog.block(grant.block)
        block?.isPrivate == true && current(grant, block.consent)?.state == GrantState.ALLOWED
    }

    // The person's own switches

    /**
     * The switch on the access screen. Turning on what would bring private data and an own address together is
     * refused until the person has answered that question with "Allow sending".
     *
     * @param operations for health, the types that are on. Null means all the app asks for.
     */
    suspend fun switch(
        tx: Transaction, app: InstalledApp, manifest: Manifest, name: String, on: Boolean,
        operations: Set<String>?, choice: String?,
    ) {
        val facts = tx.facts(app.appId)
        if (name == Grant.WEB) {
            if (manifest.webAddresses.isEmpty()) throw notDeclared(app.name, name)
            if (on && facts.privateKinds.isNotEmpty() && facts.sending != Sending.BOTH) throw sendingFirst(app.name)
            tx.putGrant(webGrant(app.appId, on))
            return
        }
        val asked = manifest.block(name)
        val block = catalog.block(name)
        if (asked == null || block == null) throw notDeclared(app.name, name)
        val declared = asked.operations.toSet()
        val allowed = if (on) declared intersect (operations ?: declared) else emptySet()
        if (block.isPrivate && allowed.isNotEmpty() && addressAllowed(tx, app.appId) && facts.sending != Sending.BOTH) {
            throw sendingFirst(app.name)
        }
        val grant = grant(tx, app.appId, block)
        val keeps = grant?.takeIf { it.state == GrantState.ALLOWED }
        tx.putGrant(
            Grant(
                app.appId, name,
                state = if (allowed.isEmpty()) GrantState.OFF else GrantState.ALLOWED,
                operations = allowed, asked = declared, choice = choice ?: grant?.choice, consent = block.consent,
                decidedAt = if (allowed.isEmpty()) clock.wallMillis() else keeps?.decidedAt ?: clock.wallMillis(),
                kept = grant?.kept,
            ),
        )
        if (block.isPrivate && allowed.isNotEmpty()) {
            tx.putFacts(app.appId, facts.copy(privateKinds = facts.privateKinds + kinds(block, allowed)))
        }
    }

    /** The person's answer about sending, given or changed on the access screen. */
    suspend fun answerAboutSending(tx: Transaction, appId: String, sending: Sending) {
        val facts = tx.facts(appId)
        tx.putFacts(appId, facts.copy(sending = sending))
        if (sending == Sending.APART && facts.privateKinds.isNotEmpty()) turnOff(tx, appId, Grant.WEB)
    }

    /** What a phone block chose for this app at its first answer. It is never replaced. */
    suspend fun keep(tx: Transaction, appId: String, block: Block, value: String) {
        val grant = grant(tx, appId, block)?.takeIf { it.kept == null } ?: return
        if (value.length <= MAX_KEPT_CHARS) tx.putGrant(grant.copy(kept = value))
    }

    // The mark

    /** Marks an app as one that has held private data. For what an assistant copied into it. */
    suspend fun mark(tx: Transaction, appId: String, kinds: Set<String>) {
        val facts = tx.facts(appId)
        if (!facts.privateKinds.containsAll(kinds)) tx.putFacts(appId, facts.copy(privateKinds = facts.privateKinds + kinds))
    }

    private fun kinds(block: Block, operations: Set<String>) = operations.map { "${block.name}.$it" }.toSet()

    // Installing

    /**
     * Called in the transaction that installs [app]. An update keeps what the new description still asks for. A new
     * block or operation was never asked. A longer period or a changed address counts as not asked, and what was
     * dropped loses its grant and what was kept from it. The mark stays, because the saved copies stay.
     *
     * @param before the description the grants were given for. Null when it can't be read any more: then nobody can
     * tell what was agreed to, and everything is asked again.
     */
    suspend fun installed(
        tx: Transaction, app: InstalledApp, before: Manifest?, now: Manifest, arrival: Arrival, update: Boolean,
    ) {
        val facts = tx.facts(app.appId)
        // An update that was made here doesn't make someone else's app the person's own.
        var next = facts.copy(arrival = if (update && arrival == Arrival.MADE_HERE) facts.arrival else arrival)
        if (update) {
            val sameAddresses = before != null && before.webAddresses.toSet() == now.webAddresses.toSet()
            for (grant in tx.grants(app.appId)) {
                if (grant.block == Grant.WEB) {
                    if (!sameAddresses) tx.deleteGrant(app.appId, Grant.WEB)
                    continue
                }
                val block = catalog.block(grant.block)
                val asked = now.block(grant.block)
                val was = before?.block(grant.block)
                val longer = asked != null && was != null && days(asked, block) > days(was, block)
                val stillAsked = grant.asked intersect asked?.operations.orEmpty().toSet()
                if (block == null || asked == null || was == null || longer || stillAsked.isEmpty()) {
                    tx.deleteGrant(app.appId, grant.block)
                } else if (stillAsked != grant.asked) {
                    tx.putGrant(grant.copy(operations = grant.operations intersect stillAsked, asked = stillAsked))
                }
            }
            for (name in catalog.blocks.map { it.name } + Grant.WEB) {
                val same = before != null &&
                    if (name == Grant.WEB) sameAddresses else before.block(name) == now.block(name)
                if (!same) tx.deleteCached(app.appId, name)
            }
            // The answer about sending named the addresses.
            if (!sameAddresses) next = next.copy(sending = null)
        }
        if (next != facts) tx.putFacts(app.appId, next)
    }

    private fun days(asked: AccessRequest, block: Block?) = asked.days ?: block?.maxDays ?: 0

    fun removed(appId: String) {
        asking.remove(appId)
    }

    companion object {
        private const val OWN_ADDRESS = "its own address"
        private const val MAX_KEPT_CHARS = 100
    }
}

internal fun accessOff(appName: String, what: String) = Refusal(
    RefusalCode.ACCESS_OFF,
    "$appName may not use $what. You can turn this on in Access.",
)

internal fun notDeclared(appName: String, what: String) =
    Refusal(RefusalCode.APP_ACCESS_MISSING, "$appName did not ask to use $what.")

private fun sendingFirst(appName: String) = Refusal(
    RefusalCode.ACCESS_OFF,
    "$appName can't have this while your private data and its own address are kept apart. " +
        "Allow sending first, or leave it off.",
)
