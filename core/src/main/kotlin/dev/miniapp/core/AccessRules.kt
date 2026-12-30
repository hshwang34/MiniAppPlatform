package dev.miniapp.core

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog

internal enum class Use { ALLOWED, OFF, ASK }

/**
 * Decides what an app may use now, and what the person has to be asked before it may use more. It only reads: what
 * the person answers is saved by [AccessQuestions] and [BlockSwitches].
 */
internal class AccessRules(private val catalog: Catalog) {
    /** A grant counts only while the catalog asks for nothing more than the person agreed to. */
    private fun current(grant: Grant?, consent: Int) = grant?.takeIf { it.consent >= consent }

    suspend fun grant(tx: ReadTransaction, appId: String, block: Block): Grant? =
        current(tx.grant(appId, block.name), block.consent)

    suspend fun webGrant(tx: ReadTransaction, appId: String): Grant? =
        current(tx.grant(appId, Grant.WEB), Grant.WEB_CONSENT)

    suspend fun addressAllowed(tx: ReadTransaction, appId: String) = webGrant(tx, appId)?.state == GrantState.ALLOWED

    // What an app may use now

    /** @param addresses the app's own addresses, as its description names them. */
    suspend fun useOfBlock(
        tx: ReadTransaction,
        appId: String,
        block: Block,
        operation: String,
        addresses: List<String>,
    ): Use {
        val grant = grant(tx, appId, block) ?: return Use.ASK
        return when {
            grant.state == GrantState.OFF -> Use.OFF
            operation !in grant.asked -> Use.ASK
            operation !in grant.operations -> Use.OFF
            !block.isPrivate || !addressAllowed(tx, appId) -> Use.ALLOWED
            // Private data and an own address only work together after the person's yes to exactly these.
            else -> tx.facts(appId).let { it.together(it.privateKinds + block.kind(operation), addresses) }
        }
    }

    suspend fun useOfWeb(tx: ReadTransaction, appId: String, addresses: List<String>): Use {
        val grant = webGrant(tx, appId) ?: return Use.ASK
        if (grant.state == GrantState.OFF) return Use.OFF
        // The mark alone decides, also when the private block was switched off since: the app may hold copies.
        val facts = tx.facts(appId)
        return facts.together(facts.privateKinds, addresses)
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
                        block.name,
                        asked.operations,
                        state,
                        allowed.ifEmpty { asked.operations },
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

    // The questions

    /**
     * The question about a block, for a page's first call and for the person's switch alike. One place writes it, so
     * that a yes on the access screen is a yes to the same words.
     *
     * @param open which of the operations the app asks for are asked about now.
     */
    fun useBlock(
        app: InstalledApp,
        manifest: Manifest,
        block: Block,
        asked: AccessRequest,
        reads: List<String>,
        open: (String) -> Boolean,
    ) = Question.UseBlock(
        app,
        block,
        operations = block.operations.filter { it.name in asked.operations && open(it.name) },
        reason = asked.reason,
        days = if (block.maxDays == null) null else asked.days ?: block.maxDays,
        alsoUses = manifest.access.mapNotNull { catalog.block(it.name.orEmpty()) }
            .filter { it.kind == BlockKind.SERVICE },
        hasOwnAddress = manifest.webAddresses.isNotEmpty(),
        // A service that comes to an app later, in an update, can be sent what the app read before.
        alsoReads = if (block.kind == BlockKind.SERVICE) reads else emptyList(),
    )

    /**
     * The private kinds an app has held, by its mark, or may read now, by what the person allowed. In the catalog's
     * order, and after it what the catalog no longer has.
     */
    suspend fun privateOf(tx: ReadTransaction, appId: String): List<String> {
        val allowed = tx.grants(appId).filter { it.state == GrantState.ALLOWED }.flatMap { grant ->
            catalog.block(grant.block)?.takeIf { it.isPrivate }?.let { it.kinds(grant.operations) }.orEmpty()
        }
        val all = tx.facts(appId).privateKinds + allowed
        val order = catalog.blocks.flatMap { block -> block.operations.map { block.kind(it.name) } }
        return order.filter { it in all } + (all - order.toSet()).sorted()
    }

    suspend fun useAddress(tx: ReadTransaction, app: InstalledApp, manifest: Manifest) = Question.UseAddress(
        app,
        manifest.webAddresses,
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
        tx: ReadTransaction,
        app: InstalledApp,
        manifest: Manifest,
        name: String,
        operations: Set<String>?,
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

    /**
     * The question about sending that the person must answer with yes before this switch can go on, or null when
     * there is none.
     */
    suspend fun sendingQuestion(
        tx: ReadTransaction,
        app: InstalledApp,
        manifest: Manifest,
        name: String,
        operations: Set<String>?,
    ): Question.SendPrivate? {
        val facts = tx.facts(app.appId)
        val addresses = manifest.webAddresses
        val kinds = if (name == Grant.WEB) facts.privateKinds else {
            val block = catalog.block(name)?.takeIf { it.isPrivate } ?: return null
            val declared = manifest.block(name)?.operations.orEmpty().toSet()
            if (!addressAllowed(tx, app.appId)) return null
            facts.privateKinds + block.kinds(declared intersect (operations ?: declared))
        }
        if (addresses.isEmpty() || kinds.isEmpty() || facts.covers(kinds, addresses)) return null
        val readsNow = readsNow(tx, app.appId) || name != Grant.WEB
        return Question.SendPrivate(app, addresses, kinds, readsNow, facts.covered(addresses))
    }

    suspend fun readsNow(tx: ReadTransaction, appId: String) = tx.grants(appId).any { grant ->
        val block = catalog.block(grant.block)
        block?.isPrivate == true && current(grant, block.consent)?.state == GrantState.ALLOWED
    }
}

/** How a refusal names the addresses of an app itself. Every other block has a title. */
internal const val OWN_ADDRESS = "its own address"

internal fun accessOff(appName: String, what: String) = Refusal(
    RefusalCode.ACCESS_OFF,
    "$appName may not use $what. You can turn this on in Access.",
)

internal fun notDeclared(appName: String, what: String) =
    Refusal(RefusalCode.APP_ACCESS_MISSING, "$appName did not ask to use $what.")
