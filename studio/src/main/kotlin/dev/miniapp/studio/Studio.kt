package dev.miniapp.studio

import android.content.Context
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.ScriptedBuilder
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable

/**
 * What the platform does for Studio. The signature check, the package rules, the question to the person and
 * installing all belong to the platform. Studio only hands over a package and hears what became of it.
 */
interface AppInstaller {
    /** The mini-apps on this phone, or null when the platform can't be asked right now. */
    suspend fun installed(): List<InstalledApp>?

    /**
     * Has the platform check the package and ask the person, and waits for the answer. The platform must refuse
     * a package that is not [FinishedApp.packageId] in [FinishedApp.version].
     *
     * Throw an exception only when it isn't known what happened, for example because the platform stopped.
     */
    suspend fun install(app: FinishedApp): InstallOutcome
}

/** @param packageId and [version] are what the person approved in Studio. The package itself is unchecked. */
class FinishedApp(val packageId: String, val version: Int, val bytes: ByteArray)

/** As the platform knows it from a checked package. */
@Serializable
data class InstalledApp(val packageId: String, val name: String, val version: Int)

sealed interface InstallOutcome {
    data class Installed(val app: InstalledApp, val assistantAccessTurnedOff: Boolean) : InstallOutcome

    /** The person said no, or left the platform's screen. */
    data object Declined : InstallOutcome

    /** @param reason the platform's own sentence for the person. */
    data class Refused(val reason: String) : InstallOutcome
}

/**
 * Everything Studio needs. Keep one for the whole app.
 *
 * @param folder private storage for projects.
 * @param connection null when this build has no way to a builder.
 */
class Studio(
    folder: File,
    internal val connection: BuilderConnection?,
    internal val installer: AppInstaller,
) {
    internal val store = ProjectStore(File(folder, "projects"))

    /** Replaced in tests, which can't speak. */
    internal var dictation: (Context) -> Dictation = ::AndroidDictation

    /** For work that must finish after its screen is gone. */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Apps can be installed or removed without Studio, and Studio can stop while the platform installs. */
    internal suspend fun refreshInstalled() {
        val apps = installer.installed() ?: return
        for (project in store.all.first()) store.update(project.key) { it.withInstalled(apps) }
    }
}

/** The builder with prepared answers. Its packages are only in debug builds made with a development key. */
fun practiceBuilder(context: Context, folder: File): BuilderConnection = ScriptedBuilder(folder, { version ->
    try {
        context.assets.open("practice-$version.miniapp").use { it.readBytes() }
    } catch (_: IOException) {
        null
    }
})
