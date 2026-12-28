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
 * @property decidedAt when the person last decided anything about this block.
 * @property decided when each operation in [operations] was allowed. A health type that was allowed later reads back
 * only from its own yes, not from the first one.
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
    val decided: Map<String, Long> = emptyMap(),
) {
    /** When [operation] was allowed. */
    fun decidedAt(operation: String): Long = decided[operation] ?: decidedAt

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

    /**
     * Made in Studio on this phone from someone else's app. Its addresses may still be the ones the other person
     * chose, and nothing says whether the person looked at them, so it counts as someone else's.
     */
    REMIX,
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
 * @property sendingKinds what a yes to that question named: the private data that may be sent. A kind that is not in
 * it was never asked about, whatever [sending] says.
 * @property sendingAddresses the addresses a yes named.
 * @property shownDay the day [shownCount] counts notifications for, by the phone's own calendar.
 * @property heldOutsideText the mark "holds text from outside": a version of the app could get text that someone
 * outside wrote, and may have saved it. Like [privateKinds] it goes only when the app is removed.
 */
data class AppFacts(
    val arrival: Arrival = Arrival.FILE,
    val opened: Boolean = false,
    val privateKinds: Set<String> = emptySet(),
    val sending: Sending? = null,
    val sendingKinds: Set<String> = emptySet(),
    val sendingAddresses: Set<String> = emptySet(),
    val notificationsOn: Boolean = true,
    val shownDay: String? = null,
    val shownCount: Int = 0,
    val heldOutsideText: Boolean = false,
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
     * @property alsoReads for a listed service: the private kinds the app has held or may read, such as
     * `location.current`, for the line that says what can go to the service.
     * @property hasOwnAddress then [SendPrivate] follows on its own. The line about [alsoUses] is shown all the same.
     */
    data class UseBlock(
        override val app: InstalledApp,
        val block: Block,
        val operations: List<Operation>,
        val reason: String,
        val days: Int?,
        val alsoUses: List<Block>,
        val hasOwnAddress: Boolean,
        val alsoReads: List<String> = emptyList(),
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
     * @property kinds everything a yes would cover: what the app has been able to read, such as `health.sleep`, and
     * what it is about to get.
     * @property covered the part of [kinds] that the person said yes to before. Empty at the first time.
     * @property readsNow false when all of that was switched off since. The app may still hold copies.
     */
    data class SendPrivate(
        override val app: InstalledApp,
        val addresses: List<String>,
        val kinds: Set<String>,
        val readsNow: Boolean,
        val covered: Set<String> = emptySet(),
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

/** Ends a call that waits for a question when its screen is hidden or left. Nobody answered, so nothing is saved. */
internal class ScreenHidden : CancellationException("The screen is not shown any more")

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

    private suspend fun webGrant(tx: ReadTransaction, appId: String) = current(tx.grant(appId, Grant.WEB), Grant.WEB_CONSENT)

    private suspend fun addressAllowed(tx: ReadTransaction, appId: String) =
        webGrant(tx, appId)?.state == GrantState.ALLOWED

    // Private data and an own address

    /** True when the person's yes to sending named every one of [kinds] and exactly these addresses. */
    private fun covers(facts: AppFacts, kinds: Set<String>, addresses: List<String>) = facts.sending == Sending.BOTH &&
        facts.sendingKinds.containsAll(kinds) && facts.sendingAddresses == addresses.toSet()

    /**
     * Whether [kinds] and the app's addresses may be used together. A yes counts only for what it named, so a kind
     * that came later is asked about again. A no counts for everything.
     */
    private fun together(facts: AppFacts, kinds: Set<String>, addresses: List<String>): Use = when {
        kinds.isEmpty() || covers(facts, kinds, addresses) -> Use.ALLOWED
        facts.sending == Sending.APART -> Use.OFF
        else -> Use.ASK
    }

    private fun covered(facts: AppFacts, addresses: List<String>) =
        if (facts.sending == Sending.BOTH && facts.sendingAddresses == addresses.toSet()) facts.sendingKinds else emptySet()

    private fun yes(facts: AppFacts, kinds: Set<String>, addresses: List<String>) =
        facts.copy(sending = Sending.BOTH, sendingKinds = kinds, sendingAddresses = addresses.toSet())

    private fun no(facts: AppFacts) =
        facts.copy(sending = Sending.APART, sendingKinds = emptySet(), sendingAddresses = emptySet())

    // What an app may use now

    /** @param addresses the app's own addresses, as its description names them. */
    suspend fun useOfBlock(
        tx: ReadTransaction, appId: String, block: Block, operation: String, addresses: List<String>,
    ): Use {
        val grant = grant(tx, appId, block) ?: return Use.ASK
        return when {
            grant.state == GrantState.OFF -> Use.OFF
            operation !in grant.asked -> Use.ASK
            operation !in grant.operations -> Use.OFF
            !block.isPrivate || !addressAllowed(tx, appId) -> Use.ALLOWED
            // Private data and an own address only work together after the person's yes to exactly these.
            else -> tx.facts(appId).let { together(it, it.privateKinds + kind(block, operation), addresses) }
        }
    }

    suspend fun useOfWeb(tx: ReadTransaction, appId: String, addresses: List<String>): Use {
        val grant = webGrant(tx, appId) ?: return Use.ASK
        if (grant.state == GrantState.OFF) return Use.OFF
        // The mark alone decides, also when the private block was switched off since: the app may hold copies.
        val facts = tx.facts(appId)
        return together(facts, facts.privateKinds, addresses)
    }

    /** What a page and the access screen are told. It never asks. */
    suspend fun list(tx: ReadTransaction, appId: String, manifest: Manifest): List<BlockAccess> {
        val addresses = manifest.webAddresses
        return manifest.access.mapNotNull { asked ->
            when (asked.capability) {
                Manifest.WEB -> BlockAccess(Grant.WEB, emptyList(), state(useOfWeb(tx, appId, addresses)), emptyList())
                Manifest.BLOCK -> catalog.block(asked.name.orEmpty())?.let { block ->
                    val uses = asked.operations.associateWith { useOfBlock(tx, appId, block, it, addresses) }
                    val allowed = asked.operations.filter { uses[it] == Use.ALLOWED }
                    val state = when {
                        allowed.isNotEmpty() -> AccessState.ALLOWED
                        uses.values.any { it == Use.ASK } -> AccessState.NOT_ASKED
                        else -> AccessState.OFF
                    }
                    BlockAccess(
                        block.name, asked.operations, state, allowed.ifEmpty { asked.operations },
                        grant(tx, appId, block)?.choice,
                    )
                }
                else -> null
            }
        }
    }

    private fun state(use: Use) = when (use) {
        Use.ALLOWED -> AccessState.ALLOWED
        Use.OFF -> AccessState.OFF
        Use.ASK -> AccessState.NOT_ASKED
    }

    // Asking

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
                when (useOfBlock(tx, app.appId, block, operation, addresses)) {
                    Use.ALLOWED -> null
                    Use.OFF -> throw accessOff(app.name, block.title)
                    Use.ASK -> {
                        val asked = scope.manifest.block(block.name) ?: throw notDeclared(app.name, block.name)
                        val before = grant(tx, app.appId, block)?.asked.orEmpty()
                        // The operation was asked about, so only its sending is open.
                        if (operation in before) Ask(null) else Ask(
                            useBlock(app, scope.manifest, block, asked, privateOf(tx, app.appId)) { it !in before },
                        )
                    }
                }
            } ?: return@oneAtATime
            val first = ask.first
            settle(
                first, visible,
                second = { answer ->
                    val ticked = if (first == null) emptySet() else ticked(first, answer)
                    if (!block.isPrivate || first != null && ticked.isEmpty()) null else store.read { tx ->
                        val facts = tx.facts(app.appId)
                        // Before anything of it can be read: what the yes would add to what the app holds.
                        val kinds = facts.privateKinds + kinds(block, ticked) +
                            if (first == null) setOf(kind(block, operation)) else emptySet()
                        if (!addressAllowed(tx, app.appId) || covers(facts, kinds, addresses)) null
                        else Question.SendPrivate(app, addresses, kinds, readsNow = true, covered = covered(facts, addresses))
                    }
                },
                save = { answer, sending, shown -> saveBlock(app, block, first, answer, sending, shown, addresses) },
            )
            store.read { tx ->
                if (useOfBlock(tx, app.appId, block, operation, addresses) != Use.ALLOWED) throw accessOff(app.name, block.title)
            }
        }

    /** The same for the app's own addresses. */
    suspend fun decideWeb(scope: AppScope, visible: () -> Unit) = oneAtATime(scope.app.appId) {
        val app = scope.app
        val addresses = scope.manifest.webAddresses
        val ask = store.read { tx ->
            scope.requireOpen(tx)
            when (useOfWeb(tx, app.appId, addresses)) {
                Use.ALLOWED -> null
                Use.OFF -> throw accessOff(app.name, OWN_ADDRESS)
                Use.ASK -> if (webGrant(tx, app.appId) != null) Ask(null) else Ask(useAddress(tx, app, scope.manifest))
            }
        } ?: return@oneAtATime
        settle(
            ask.first, visible,
            second = { _ ->
                store.read { tx ->
                    val facts = tx.facts(app.appId)
                    if (together(facts, facts.privateKinds, addresses) == Use.ALLOWED) null else Question.SendPrivate(
                        app, addresses, facts.privateKinds, readsNow(tx, app.appId), covered(facts, addresses),
                    )
                }
            },
            save = { answer, sending, shown -> saveWeb(app, ask.first != null, answer, sending, shown, addresses) },
        )
        store.read { tx -> if (useOfWeb(tx, app.appId, addresses) != Use.ALLOWED) throw accessOff(app.name, OWN_ADDRESS) }
    }

    /**
     * The question about a block, for a page's first call and for the person's switch alike. One place writes it, so
     * that a yes on the access screen is a yes to the same words.
     *
     * @param open which of the operations the app asks for are asked about now.
     */
    private fun useBlock(
        app: InstalledApp, manifest: Manifest, block: Block, asked: AccessRequest, reads: List<String>,
        open: (String) -> Boolean,
    ) =
        Question.UseBlock(
            app, block,
            operations = block.operations.filter { it.name in asked.operations && open(it.name) },
            reason = asked.reason,
            days = if (block.maxDays == null) null else asked.days ?: block.maxDays,
            alsoUses = manifest.access.mapNotNull { catalog.block(it.name.orEmpty()) }.filter { it.kind == BlockKind.SERVICE },
            hasOwnAddress = manifest.webAddresses.isNotEmpty(),
            // A service that comes to an app later, in an update, can be sent what the app read before.
            alsoReads = if (block.kind == BlockKind.SERVICE) reads else emptyList(),
        )

    /**
     * The private kinds an app has held, by its mark, or may read now, by what the person allowed. In the catalog's
     * order, and after it what the catalog no longer has.
     */
    private suspend fun privateOf(tx: ReadTransaction, appId: String): List<String> {
        val allowed = tx.grants(appId).filter { it.state == GrantState.ALLOWED }.flatMap { grant ->
            catalog.block(grant.block)?.takeIf { it.isPrivate }?.let { kinds(it, grant.operations) }.orEmpty()
        }
        val all = tx.facts(appId).privateKinds + allowed
        val order = catalog.blocks.flatMap { block -> block.operations.map { kind(block, it.name) } }
        return order.filter { it in all } + (all - order.toSet()).sorted()
    }

    private suspend fun useAddress(tx: ReadTransaction, app: InstalledApp, manifest: Manifest) = Question.UseAddress(
        app, manifest.webAddresses,
        reason = manifest.access.find { it.capability == Manifest.WEB }?.reason.orEmpty(),
        chosenBySomeoneElse = tx.facts(app.appId).arrival != Arrival.MADE_HERE,
    )

    /**
     * The question that the person must say yes to before this switch goes on: the one the app's page would get,
     * for what the switch would add. Null when it adds nothing to what is allowed.
     *
     * @param operations those that are on afterwards. Null means all the app asks for.
     */
    suspend fun switchQuestion(
        tx: ReadTransaction, app: InstalledApp, manifest: Manifest, name: String, operations: Set<String>?,
    ): Question? {
        if (name == Grant.WEB) {
            if (manifest.webAddresses.isEmpty()) throw notDeclared(app.name, name)
            return if (webGrant(tx, app.appId)?.state == GrantState.ALLOWED) null else useAddress(tx, app, manifest)
        }
        val asked = manifest.block(name)
        val block = catalog.block(name)
        if (asked == null || block == null) throw notDeclared(app.name, name)
        val on = grant(tx, app.appId, block)?.takeIf { it.state == GrantState.ALLOWED }?.operations.orEmpty()
        val wanted = operations ?: asked.operations.toSet()
        return useBlock(app, manifest, block, asked, privateOf(tx, app.appId)) { it in wanted && it !in on }
            .takeIf { it.operations.isNotEmpty() }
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
        app: InstalledApp, block: Block, first: Question.UseBlock?, answer: Answer, sending: Sending?,
        shown: Question.SendPrivate?, addresses: List<String>,
    ) = store.transaction { tx ->
        tx.requireRevision(app.appId, app.revision)
        val before = tx.facts(app.appId)
        val grant = grant(tx, app.appId, block)
        val keeps = grant?.takeIf { it.state == GrantState.ALLOWED }
        var ticked = if (first == null) emptySet() else ticked(first, answer)
        var facts = before
        val wanted = kinds(block, keeps?.operations.orEmpty() + ticked)
        // A "no" to the first question brings nothing together, and is saved as it is.
        val adds = first == null || ticked.isNotEmpty()
        if (block.isPrivate && adds && wanted.isNotEmpty() && addressAllowed(tx, app.appId)) {
            val all = before.privateKinds + wanted
            // What the app holds already that no yes covers.
            val holds = together(before, before.privateKinds, addresses) != Use.ALLOWED
            when {
                covers(before, all, addresses) -> {}
                // Nobody answered about sending, because it only became a question meanwhile. Nothing is decided.
                sending == null || shown == null -> return@transaction
                // A yes counts for what the question named. If the app holds more by now, it is asked again.
                sending == Sending.BOTH ->
                    if (answers(shown, app, all, addresses)) facts = yes(facts, shown.kinds, addresses) else return@transaction
                // Kept apart. An app that holds private data keeps reading it, so there the address goes off.
                holds -> {
                    turnOff(tx, app.appId, Grant.WEB)
                    facts = no(facts)
                }
                // Otherwise what was allowed before stays as it is, and the new part stays off.
                else -> {
                    ticked = emptySet()
                    if (before.sending != Sending.BOTH) facts = no(facts)
                }
            }
        }
        val now = clock.wallMillis()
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
        if (block.isPrivate) facts = facts.copy(privateKinds = facts.privateKinds + kinds(block, ticked))
        if (facts != before) tx.putFacts(app.appId, facts)
    }

    private suspend fun saveWeb(
        app: InstalledApp, asked: Boolean, answer: Answer, sending: Sending?, shown: Question.SendPrivate?,
        addresses: List<String>,
    ) = store.transaction { tx ->
        tx.requireRevision(app.appId, app.revision)
        val before = tx.facts(app.appId)
        val mixes = together(before, before.privateKinds, addresses) != Use.ALLOWED
        when {
            asked && !answer.allowed -> tx.putGrant(webGrant(app.appId, on = false))
            !mixes -> if (asked) tx.putGrant(webGrant(app.appId, on = true))
            // A yes counts for what the question named. If the app holds more by now, nothing is decided.
            sending == Sending.BOTH -> if (shown != null && answers(shown, app, before.privateKinds, addresses)) {
                if (asked) tx.putGrant(webGrant(app.appId, on = true))
                tx.putFacts(app.appId, yes(before, shown.kinds, addresses))
            }
            // For an app that has held private data, the address is the newer one and goes off.
            sending == Sending.APART -> {
                tx.putGrant(webGrant(app.appId, on = false))
                tx.putFacts(app.appId, no(before))
            }
            // Nobody answered about sending, so nothing is decided and both are asked again.
            else -> {}
        }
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

    /**
     * True when [question] is the one that stands now: asked for this version of the app, naming every kind that is
     * needed now, and exactly the addresses of now. An update or a new mark since it was shown makes it another
     * question, which the person has not answered.
     */
    private fun answers(question: Question.SendPrivate, app: InstalledApp, needed: Set<String>, addresses: List<String>) =
        question.app.appId == app.appId && question.app.revision == app.revision &&
            question.kinds.containsAll(needed) && question.addresses.toSet() == addresses.toSet()

    // The person's own switches

    /**
     * The question about sending that the person must answer with yes before this switch can go on, or null when
     * there is none.
     */
    suspend fun sendingQuestion(
        tx: ReadTransaction, app: InstalledApp, manifest: Manifest, name: String, operations: Set<String>?,
    ): Question.SendPrivate? {
        val facts = tx.facts(app.appId)
        val addresses = manifest.webAddresses
        val kinds = if (name == Grant.WEB) facts.privateKinds else {
            val block = catalog.block(name)?.takeIf { it.isPrivate } ?: return null
            val declared = manifest.block(name)?.operations.orEmpty().toSet()
            if (!addressAllowed(tx, app.appId)) return null
            facts.privateKinds + kinds(block, declared intersect (operations ?: declared))
        }
        if (addresses.isEmpty() || kinds.isEmpty() || covers(facts, kinds, addresses)) return null
        return Question.SendPrivate(app, addresses, kinds, readsNow(tx, app.appId) || name != Grant.WEB, covered(facts, addresses))
    }

    /**
     * The switch on the access screen. Turning on what would bring private data and an own address together is
     * refused, unless the person has said yes to sending exactly that.
     *
     * @param operations for health, the types that are on. Null means all the app asks for.
     * @param sendPrivate the question from [sendingQuestion] that the person said yes to. The yes is saved for what
     * that question named. If the app was updated or holds more since it was shown, the switch is refused whole, so
     * that the question is asked again.
     * @param shown the question from [switchQuestion] that the person said yes to. It was written for one version of
     * the app. After an update it is not what stands now, and the switch is refused whole.
     * @return the grant as it was before.
     */
    suspend fun switch(
        tx: Transaction, app: InstalledApp, manifest: Manifest, name: String, on: Boolean,
        operations: Set<String>?, choice: String?, sendPrivate: Question.SendPrivate?, shown: Question? = null,
    ): Grant? {
        if (shown != null && (shown.app.appId != app.appId || shown.app.revision != app.revision)) throw askAgain(app.name)
        val before = tx.facts(app.appId)
        // Also when the switch would need no yes any more: the person answered about another state of the app.
        if (sendPrivate != null && !answers(sendPrivate, app, before.privateKinds, manifest.webAddresses)) {
            throw askAgain(app.name)
        }
        var facts = before
        val addresses = manifest.webAddresses
        if (name == Grant.WEB) {
            if (addresses.isEmpty()) throw notDeclared(app.name, name)
            if (on && together(before, before.privateKinds, addresses) != Use.ALLOWED) {
                if (sendPrivate == null) throw sendingFirst(app.name)
                facts = yes(facts, sendPrivate.kinds, addresses)
            }
            val was = webGrant(tx, app.appId)
            tx.putGrant(webGrant(app.appId, on))
            if (facts != before) tx.putFacts(app.appId, facts)
            return was
        }
        val asked = manifest.block(name)
        val block = catalog.block(name)
        if (asked == null || block == null) throw notDeclared(app.name, name)
        val declared = asked.operations.toSet()
        val allowed = if (on) declared intersect (operations ?: declared) else emptySet()
        if (block.isPrivate && allowed.isNotEmpty() && addressAllowed(tx, app.appId)) {
            val all = before.privateKinds + kinds(block, allowed)
            if (!covers(before, all, addresses)) {
                if (sendPrivate == null) throw sendingFirst(app.name)
                if (!sendPrivate.kinds.containsAll(all)) throw askAgain(app.name)
                facts = yes(facts, sendPrivate.kinds, addresses)
            }
        }
        val grant = grant(tx, app.appId, block)
        val keeps = grant?.takeIf { it.state == GrantState.ALLOWED }
        val now = clock.wallMillis()
        tx.putGrant(
            Grant(
                app.appId, name,
                state = if (allowed.isEmpty()) GrantState.OFF else GrantState.ALLOWED,
                operations = allowed, asked = declared, choice = choice ?: grant?.choice, consent = block.consent,
                decidedAt = now, kept = grant?.kept,
                // A type that was on stays with its own time. One that is turned on now starts now.
                decided = allowed.associateWith { type -> keeps?.takeIf { type in it.operations }?.decidedAt(type) ?: now },
            ),
        )
        if (block.isPrivate) facts = facts.copy(privateKinds = facts.privateKinds + kinds(block, allowed))
        if (facts != before) tx.putFacts(app.appId, facts)
        return grant
    }

    /**
     * The person's answer about sending, given or changed on the access screen. A yes covers what [question] named,
     * and is refused when that is not what stands now.
     *
     * @param question from [sendingQuestion] for `web`. Needed for a yes.
     */
    suspend fun answerAboutSending(
        tx: Transaction, app: InstalledApp, sending: Sending, question: Question.SendPrivate?, addresses: List<String>,
    ) {
        val appId = app.appId
        val facts = tx.facts(appId)
        if (sending == Sending.BOTH) {
            if (question == null || !answers(question, app, facts.privateKinds, addresses)) throw askAgain(app.name)
            tx.putFacts(appId, yes(facts, question.kinds, addresses))
        } else {
            tx.putFacts(appId, no(facts))
            if (facts.privateKinds.isNotEmpty()) turnOff(tx, appId, Grant.WEB)
        }
    }

    /** What a phone block chose for this app at its first answer. It is never replaced. */
    suspend fun keep(tx: Transaction, appId: String, block: Block, value: String) {
        val grant = grant(tx, appId, block)?.takeIf { it.kept == null } ?: return
        if (value.length <= MAX_KEPT_CHARS) tx.putGrant(grant.copy(kept = value))
    }

    // The mark

    /**
     * Marks an app as one that has held private data. For what an assistant copied into it. No yes to sending named
     * these kinds, so an address of the app is asked about again before it is read.
     */
    suspend fun mark(tx: Transaction, appId: String, kinds: Set<String>, outsideText: Boolean = false) {
        val facts = tx.facts(appId)
        // Text from outside is its own mark: it changes how an assistant is told, not what the app may send.
        val next = facts.copy(privateKinds = facts.privateKinds + kinds, heldOutsideText = facts.heldOutsideText || outsideText)
        if (next != facts) tx.putFacts(appId, next)
    }

    private fun kinds(block: Block, operations: Set<String>) = operations.map { kind(block, it) }.toSet()

    private fun kind(block: Block, operation: String) = "${block.name}.$operation"

    // Installing

    /**
     * Called in the transaction that installs [app]. An update keeps what the new description still asks for. A new
     * block or operation was never asked. A longer period or a changed address counts as not asked, and what was
     * dropped loses its grant and what was kept from it. The mark stays, because the saved copies stay.
     *
     * So an app can make the platform ask again, by asking for more days or by dropping a block and naming it
     * again in a later version. That is meant: each time it is a new version that the person installed, and the
     * answer that was given was for less or is gone with the block.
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
                    val operations = grant.operations intersect stillAsked
                    tx.putGrant(
                        grant.copy(operations = operations, asked = stillAsked, decided = grant.decided.filterKeys { it in operations }),
                    )
                }
            }
            for (name in catalog.blocks.map { it.name } + Grant.WEB) {
                val same = before != null &&
                    if (name == Grant.WEB) sameAddresses else before.block(name) == now.block(name)
                if (!same) tx.deleteCached(app.appId, name)
            }
            // The answer about sending named the addresses.
            if (!sameAddresses) next = next.copy(sending = null, sendingKinds = emptySet(), sendingAddresses = emptySet())
        }
        // A saved copy can't be told from the rest, so the mark stays when an update drops what brought the text. An
        // old description that can't be read any more may have asked for anything.
        if (now.holdsOutsideText(catalog) || update && before?.holdsOutsideText(catalog) != false) next = next.copy(heldOutsideText = true)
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

private fun askAgain(appName: String) = Refusal(
    RefusalCode.ACCESS_OFF,
    "$appName has changed since this was asked, so nothing was turned on. Look at the question again.",
)

private fun sendingFirst(appName: String) = Refusal(
    RefusalCode.ACCESS_OFF,
    "$appName can't have this while your private data and its own address are kept apart. " +
        "Allow sending first, or leave it off.",
)
