package dev.miniapp.platform.install

import dev.miniapp.core.AppFiles
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Clock
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.Store
import dev.miniapp.core.Transaction
import dev.miniapp.core.VerifiedPackage
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What installing a package would do right now. Two are equal when a person would be told the same. */
data class InstallPlan(val pkg: VerifiedPackage, val replaces: InstalledApp?, val turnsAccessOff: Boolean)

data class Installed(val app: InstalledApp, val accessTurnedOff: Boolean)

/** The one way to install, for the Library's button and for Studio. The gateway keeps the rules. */
class Installer(
    private val store: Store,
    private val gateway: Gateway,
    private val reader: PackageReader,
    private val clock: Clock,
    private val newApps: NewApps,
) {
    /** Reads everything once and closes it. What is checked is what will be installed. */
    suspend fun read(open: () -> InputStream): VerifiedPackage =
        withContext(Dispatchers.IO) { open().use(reader::read) }.also { pkg ->
            // The install and access screens can't say yet what a block or a web address lets an app do. Until they
            // can, such an app is not added, so that nobody agrees to something that was described wrongly.
            if (pkg.manifest.formatVersion > 1) {
                throw Refusal(RefusalCode.PACKAGE_BAD_MANIFEST, "This app needs a newer version of MiniApps.")
            }
        }

    /**
     * Installs inside a transaction that is then undone. So it refuses exactly what [install] would refuse,
     * with the same words, and no rule is written down twice.
     */
    suspend fun check(pkg: VerifiedPackage): InstallPlan {
        lateinit var plan: InstallPlan
        val trial = object : Store by store {
            override suspend fun <T> transaction(block: suspend (Transaction) -> T): T = store.transaction { tx ->
                val current = tx.appByPackage(pkg.manifest.id)
                val before = current?.let { tx.access(it.appId) } ?: AssistantAccess()
                block(tx)
                val after = current?.let { tx.access(it.appId) } ?: AssistantAccess()
                plan = InstallPlan(pkg, current, before != after)
                throw Undo()
            }
        }
        try {
            Gateway(trial, NoFiles, { error("Nothing runs during a check") }, clock).install(pkg)
        } catch (_: Undo) {
        }
        return plan
    }

    suspend fun install(pkg: VerifiedPackage): Installed {
        val plan = check(pkg)
        val app = gateway.install(pkg)
        if (plan.replaces == null) newApps.add(app.appId)
        return Installed(app, plan.turnsAccessOff)
    }

    private class Undo : Exception()

    private object NoFiles : AppFiles {
        override suspend fun write(appId: String, revision: String, files: Map<String, ByteArray>) = Unit
        override suspend fun deleteOtherRevisions(appId: String, keep: String) = Unit
        override suspend fun keepOnly(appIds: Set<String>) = Unit
    }
}
