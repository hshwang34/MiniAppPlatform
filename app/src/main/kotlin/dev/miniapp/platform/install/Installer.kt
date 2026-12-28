package dev.miniapp.platform.install

import dev.miniapp.catalog.Catalog
import dev.miniapp.core.AppFiles
import dev.miniapp.core.Arrival
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Clock
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Refusal
import dev.miniapp.core.Store
import dev.miniapp.core.Transaction
import dev.miniapp.core.VerifiedPackage
import dev.miniapp.platform.connections.Kept
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What installing a package would do right now. Two are equal when a person would be told the same. */
/**
 * @property kept for an update: what the person answered about blocks and addresses, as the update leaves it. The
 * question words each line from it, so that it never asks for what was allowed long ago. Null for a new app.
 */
data class InstallPlan(
    val pkg: VerifiedPackage,
    val replaces: InstalledApp?,
    val turnsAccessOff: Boolean,
    val kept: Kept? = null,
)

data class Installed(val app: InstalledApp, val accessTurnedOff: Boolean)

/** The one way to install, for the Library's button and for Studio. The gateway keeps the rules. */
class Installer(
    private val store: Store,
    private val gateway: Gateway,
    private val reader: PackageReader,
    private val clock: Clock,
    private val newApps: NewApps,
    /** The gateway's catalog, which the install question reads too. */
    val catalog: Catalog = gateway.catalog,
) {
    /** Reads everything once and closes it. What is checked is what will be installed. */
    suspend fun read(open: () -> InputStream): VerifiedPackage =
        withContext(Dispatchers.IO) { open().use(reader::read) }

    /**
     * Installs inside a transaction that is then undone. So it refuses exactly what [install] would refuse,
     * with the same words, and no rule is written down twice.
     */
    suspend fun check(pkg: VerifiedPackage, arrival: Arrival = Arrival.FILE): InstallPlan {
        lateinit var plan: InstallPlan
        val trial = object : Store by store {
            override suspend fun <T> transaction(block: suspend (Transaction) -> T): T = store.transaction { tx ->
                val current = tx.appByPackage(pkg.manifest.id)
                val before = current?.let { tx.access(it.appId) } ?: AssistantAccess()
                block(tx)
                val after = current?.let { tx.access(it.appId) } ?: AssistantAccess()
                // Read after the update's own rules ran, so it is what will really be left.
                val kept = current?.let { Kept.of(it.manifestOrNull(), tx.grants(it.appId), catalog, tx.facts(it.appId).privateKinds) }
                plan = InstallPlan(pkg, current, before != after, kept)
                throw Undo()
            }
        }
        try {
            Gateway(trial, NoFiles, { error("Nothing runs during a check") }, clock, known = catalog).install(pkg, arrival)
        } catch (_: Undo) {
        }
        return plan
    }

    /**
     * @param arrival how the package came here. Only an app that was made in Studio on this phone counts as the
     * person's own. For any other, the question about its own addresses says that someone else chose them.
     */
    suspend fun install(pkg: VerifiedPackage, arrival: Arrival = Arrival.FILE): Installed {
        val plan = check(pkg, arrival)
        val app = gateway.install(pkg, arrival)
        if (plan.replaces == null) newApps.add(app.appId) else if (plan.turnsAccessOff) newApps.addTurnedOff(app.appId)
        return Installed(app, plan.turnsAccessOff)
    }

    private fun InstalledApp.manifestOrNull() = try {
        Manifest.parse(manifestText, catalog)
    } catch (_: Refusal) {
        null
    }

    private class Undo : Exception()

    private object NoFiles : AppFiles {
        override suspend fun write(appId: String, revision: String, files: Map<String, ByteArray>) = Unit
        override suspend fun deleteOtherRevisions(appId: String, keep: String) = Unit
        override suspend fun keepOnly(appIds: Set<String>) = Unit
    }
}
