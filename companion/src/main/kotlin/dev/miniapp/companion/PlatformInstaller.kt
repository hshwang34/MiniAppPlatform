package dev.miniapp.companion

import dev.miniapp.studio.AppInstaller
import dev.miniapp.studio.FinishedApp
import dev.miniapp.studio.InstallOutcome
import dev.miniapp.studio.InstalledApp
import dev.miniapp.studio.Unfinished
import dev.miniapp.studio.door.InstallResult
import dev.miniapp.studio.door.KnownApp
import dev.miniapp.studio.door.UnfinishedApp

/** What Studio may ask, in Studio's words. An answer that never came is thrown, never turned into a "no". */
class PlatformInstaller(private val platform: PlatformLink) : AppInstaller {
    override suspend fun installed(packageId: String): InstalledApp? = platform.installed(packageId)?.forStudio()

    override suspend fun install(app: FinishedApp): InstallOutcome {
        val answer = platform.install(app.packageId, app.version, app.bytes, app.remix)
        return when (answer.result) {
            InstallResult.INSTALLED -> InstallOutcome.Installed(
                answer.app?.forStudio() ?: throw PlatformAway(),
                answer.accessTurnedOff,
            )
            InstallResult.DECLINED -> InstallOutcome.Declined
            InstallResult.REFUSED -> InstallOutcome.Refused(answer.message ?: "MiniApps didn't install it.")
        }
    }

    override suspend fun open(packageId: String): Boolean = platform.open(packageId)

    override suspend fun unfinished(app: Unfinished?) = platform.unfinished(app?.let { UnfinishedApp(it.key, it.name) })

    private fun KnownApp.forStudio() = InstalledApp(packageId, name, version)
}
