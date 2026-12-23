package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderConnection
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * What the platform does for Studio. The signature check, the package rules and installing all stay with the
 * platform. Failures are a `Refusal`, whose message is written for the person.
 */
interface AppInstaller {
    /** Checks a signed package completely and describes it. Installs nothing. */
    suspend fun check(packageBytes: ByteArray): CheckedApp
}

/** Facts from a package whose signature has been checked. Nothing in here comes from the builder's messages. */
class CheckedApp(
    val packageId: String,
    val name: String,
    val versionCode: Int,
    /** What it saves: a title and its fields. */
    val stores: List<Pair<String, List<String>>>,
    /** What the assistant can do with it, if the person allows that. */
    val tools: List<String>,
    /** True when this replaces a version that is on the phone. */
    val isUpdate: Boolean,
    /** Set when exactly this package is on the phone already. */
    val installedAppId: String? = null,
    /** Installs exactly the package that was checked. Call it only after the person's tap. */
    val install: suspend () -> InstallResult,
)

class InstallResult(val appId: String, val assistantAccessTurnedOff: Boolean)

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

    /** For work that must finish after its screen is gone. */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** For a new project. Nothing is kept until the person writes something. */
    fun newKey(): String = ProjectStore.newKey()
}
