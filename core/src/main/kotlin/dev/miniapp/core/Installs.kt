package dev.miniapp.core

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.Catalog

/** Installs, updates and removes apps, with their files. */
internal class Installs(
    private val store: Store,
    private val files: AppFiles,
    private val clock: Clock,
    private val newId: () -> String,
    private val catalog: Catalog,
    private val versions: Versions,
) {
    suspend fun install(pkg: VerifiedPackage, arrival: Arrival): InstalledApp {
        // Whoever read the package checked it against a catalog of their own. This gateway's is the one that counts.
        val manifest = Manifest.parse(pkg.manifestText, catalog)
        val installed = store.transaction { tx ->
            val current = tx.appByPackage(manifest.id)
            if (current != null) requireUpdate(current, pkg, manifest)
            if (manifest.name != current?.name) requireDistinctName(tx, manifest)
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
            val before = current?.manifestOrNull(catalog)
            // An old description that can't be read any more, because the rules became stricter, counts as different.
            // Otherwise the app could never be repaired by an update.
            if (current != null && before?.asksForSameAs(manifest) != true) {
                tx.setAccess(app.appId, AssistantAccess(), decided = false)
            }
            keepAccess(tx, app, before, now = manifest, arrival, update = current != null)
            app
        }
        files.deleteOtherRevisions(installed.appId, installed.revision)
        versions.changed()
        return installed
    }

    private fun requireUpdate(current: InstalledApp, pkg: VerifiedPackage, manifest: Manifest) {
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

    private suspend fun requireDistinctName(tx: ReadTransaction, manifest: Manifest) {
        val other = tx.apps().find { it.packageId != manifest.id && looksTwice(listOf(it.name, manifest.name)) }
            ?: return
        refuse(
            RefusalCode.PACKAGE_NAME_TAKEN,
            "You already have a different mini-app called ${other.name}. This one was not installed, " +
                "because its name looks the same.",
        )
    }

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
    private suspend fun keepAccess(
        tx: Transaction,
        app: InstalledApp,
        before: Manifest?,
        now: Manifest,
        arrival: Arrival,
        update: Boolean,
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
                        grant.copy(
                            operations = operations,
                            asked = stillAsked,
                            decided = grant.decided.filterKeys { it in operations },
                        ),
                    )
                }
            }
            for (name in catalog.blocks.map { it.name } + Grant.WEB) {
                val same = before != null &&
                    if (name == Grant.WEB) sameAddresses else before.block(name) == now.block(name)
                if (!same) tx.deleteCached(app.appId, name)
            }
            // The answer about sending named the addresses.
            if (!sameAddresses) {
                next = next.copy(sending = null, sendingKinds = emptySet(), sendingAddresses = emptySet())
            }
        }
        // A saved copy can't be told from the rest, so the mark stays when an update drops what brought the text. An
        // old description that can't be read any more may have asked for anything.
        if (now.holdsOutsideText(catalog) || update && before?.holdsOutsideText(catalog) != false) {
            next = next.copy(heldOutsideText = true)
        }
        if (next != facts) tx.putFacts(app.appId, next)
    }

    private fun days(asked: AccessRequest, block: Block?) = asked.days ?: block?.maxDays ?: 0

    /**
     * Takes the app out of the store. Its files are left for [deleteLeftFiles].
     *
     * @return the app as it was, and the newest change that a request had saved in any app until then.
     */
    suspend fun remove(appId: String): Pair<InstalledApp, Receipt?> = store.transaction { tx ->
        (tx.requireApp(appId) to tx.lastRequested()).also { tx.deleteApp(appId) }
    }

    suspend fun deleteLeftFiles() {
        // An installation writes its files inside a transaction too, so they are never taken for left ones.
        store.transaction { tx -> files.keepOnly(tx.apps().map { it.appId }.toSet()) }
    }
}
