package dev.miniapp.core

import dev.miniapp.catalog.Catalog

/** Installs, updates and removes apps, with their files. */
internal class Installs(
    private val store: Store,
    private val files: AppFiles,
    private val clock: Clock,
    private val newId: () -> String,
    private val catalog: Catalog,
    private val rights: Rights,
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
            rights.installed(tx, app, before, now = manifest, arrival, update = current != null)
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
