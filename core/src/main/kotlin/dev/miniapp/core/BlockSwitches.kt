package dev.miniapp.core

import dev.miniapp.catalog.Catalog

/** The access screen of one app: what the person sees there, and the switches for blocks and own addresses. */
internal class BlockSwitches(
    private val store: Store,
    private val clock: Clock,
    private val catalog: Catalog,
    private val rules: AccessRules,
    private val screens: Screens,
    private val versions: Versions,
) {
    /** One press of a switch, as [Gateway.setBlockAccess] describes it. */
    class Press(
        val name: String,
        val on: Boolean,
        val operations: Set<String>?,
        val choice: String?,
        val sendPrivate: Question.SendPrivate?,
        val shown: Question?,
    )

    suspend fun access(appId: String): AppAccess = store.read { tx ->
        val app = tx.requireApp(appId)
        AppAccess(rules.list(tx, appId, manifest(app)), tx.facts(appId), tx.requestLog(appId))
    }

    suspend fun switchQuestion(appId: String, block: String, operations: Set<String>?): Question? = store.read { tx ->
        val app = tx.requireApp(appId)
        rules.switchQuestion(tx, app, manifest(app), block, operations)
    }

    suspend fun sendingQuestion(appId: String, block: String, operations: Set<String>?): Question.SendPrivate? =
        store.read { tx ->
            val app = tx.requireApp(appId)
            rules.sendingQuestion(tx, app, manifest(app), block, operations)
        }

    suspend fun switch(appId: String, press: Press) {
        val (app, before) = store.transaction { tx ->
            val app = tx.requireApp(appId)
            app to set(tx, app, manifest(app), press)
        }
        val choiceChanged = press.choice != null && before != null && before.choice != press.choice
        // Off ends everything of the block. Other types or another choice end what keeps sending, which was started
        // for the old ones: a precise watch must not go on after the person chose approximate.
        if (!press.on || press.operations != null || choiceChanged) {
            val title = catalog.block(press.name)?.title ?: OWN_ADDRESS
            screens.switched(appId, press.name, off = !press.on, accessOff(app.name, title))
        }
        versions.changed()
    }

    /**
     * Turning on what would bring private data and an own address together is refused, unless the person has said yes
     * to sending exactly that. When the app was updated or holds more since a question was shown, the switch is
     * refused whole, so that the question is asked again.
     *
     * @return the grant as it was before.
     */
    private suspend fun set(tx: Transaction, app: InstalledApp, manifest: Manifest, press: Press): Grant? {
        val shown = press.shown?.app
        if (shown != null && (shown.appId != app.appId || shown.revision != app.revision)) throw askAgain(app.name)
        val facts = tx.facts(app.appId)
        // Also when the switch would need no yes any more: the person answered about another state of the app.
        if (press.sendPrivate?.stands(app, facts.privateKinds, manifest.webAddresses) == false) throw askAgain(app.name)
        return if (press.name == Grant.WEB) setAddress(tx, app, manifest, press, facts)
        else setBlock(tx, app, manifest, press, facts)
    }

    private suspend fun setAddress(
        tx: Transaction,
        app: InstalledApp,
        manifest: Manifest,
        press: Press,
        before: AppFacts,
    ): Grant? {
        val addresses = manifest.webAddresses
        if (addresses.isEmpty()) throw notDeclared(app.name, press.name)
        var facts = before
        if (press.on && before.together(before.privateKinds, addresses) != Use.ALLOWED) {
            if (press.sendPrivate == null) throw sendingFirst(app.name)
            facts = facts.withSending(press.sendPrivate.kinds, addresses)
        }
        val was = rules.webGrant(tx, app.appId)
        tx.putGrant(addressGrant(app.appId, press.on, clock.wallMillis()))
        if (facts != before) tx.putFacts(app.appId, facts)
        return was
    }

    private suspend fun setBlock(
        tx: Transaction,
        app: InstalledApp,
        manifest: Manifest,
        press: Press,
        before: AppFacts,
    ): Grant? {
        val asked = manifest.block(press.name)
        val block = catalog.block(press.name)
        if (asked == null || block == null) throw notDeclared(app.name, press.name)
        val declared = asked.operations.toSet()
        val allowed = if (press.on) declared intersect (press.operations ?: declared) else emptySet()
        var facts = before
        if (block.isPrivate && allowed.isNotEmpty() && rules.addressAllowed(tx, app.appId)) {
            val addresses = manifest.webAddresses
            val all = before.privateKinds + block.kinds(allowed)
            if (!before.covers(all, addresses)) {
                if (press.sendPrivate == null) throw sendingFirst(app.name)
                if (!press.sendPrivate.kinds.containsAll(all)) throw askAgain(app.name)
                facts = facts.withSending(press.sendPrivate.kinds, addresses)
            }
        }
        val was = rules.grant(tx, app.appId, block)
        val keeps = was?.takeIf { it.state == GrantState.ALLOWED }
        val now = clock.wallMillis()
        tx.putGrant(
            Grant(
                app.appId, press.name,
                state = if (allowed.isEmpty()) GrantState.OFF else GrantState.ALLOWED,
                operations = allowed, asked = declared, choice = press.choice ?: was?.choice, consent = block.consent,
                decidedAt = now, kept = was?.kept,
                // A type that was on stays with its own time. One that is turned on now starts now.
                decided = allowed.associateWith { type ->
                    keeps?.takeIf { type in it.operations }?.decidedAt(type) ?: now
                },
            ),
        )
        if (block.isPrivate) facts = facts.copy(privateKinds = facts.privateKinds + block.kinds(allowed))
        if (facts != before) tx.putFacts(app.appId, facts)
        return was
    }

    suspend fun answerAboutSending(appId: String, sending: Sending, question: Question.SendPrivate?) {
        store.transaction { tx ->
            val app = tx.requireApp(appId)
            // An app whose description can't be read any more can still be kept apart.
            val addresses = app.manifestOrNull(catalog)?.webAddresses.orEmpty()
            val facts = tx.facts(appId)
            if (sending == Sending.BOTH) {
                if (question == null || !question.stands(app, facts.privateKinds, addresses)) throw askAgain(app.name)
                tx.putFacts(appId, facts.withSending(question.kinds, addresses))
            } else {
                tx.putFacts(appId, facts.keptApart())
                if (facts.privateKinds.isNotEmpty()) tx.turnAddressOff(appId, clock.wallMillis())
            }
        }
        versions.changed()
    }

    private fun manifest(app: InstalledApp) = Manifest.parse(app.manifestText, catalog)
}

private fun askAgain(appName: String) = Refusal(
    RefusalCode.ACCESS_OFF,
    "$appName has changed since this was asked, so nothing was turned on. Look at the question again.",
)

private fun sendingFirst(appName: String) = Refusal(
    RefusalCode.ACCESS_OFF,
    "$appName can't have this while your private data and its own address are kept apart. " +
        "Allow sending first, or leave it off.",
)
