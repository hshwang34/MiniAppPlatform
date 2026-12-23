package dev.miniapp.platform.install

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.assistant.door.Door
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.platform.Shortcuts
import dev.miniapp.platform.assistant.CallerCheck
import dev.miniapp.studio.door.IStudioDoor
import dev.miniapp.studio.door.StudioDoor
import javax.inject.Inject
import kotlinx.coroutines.runBlocking

/** Answers Studio about one mini-app at a time. It never says which others there are. */
@AndroidEntryPoint
class StudioDoorService : Service() {
    @Inject lateinit var gateway: Gateway
    private val callers by lazy { CallerCheck(this) }

    override fun onBind(intent: Intent): IBinder = object : IStudioDoor.Stub() {
        override fun version(): Int = checked { StudioDoor.VERSION }

        override fun installed(packageId: String?): String? = checked {
            find(packageId)?.let { Door.json.encodeToString(it.forStudio()) }
        }

        override fun open(packageId: String?): PendingIntent? = checked { find(packageId)?.let(::opening) }
    }

    private fun find(packageId: String?): InstalledApp? =
        runBlocking { gateway.apps() }.find { it.packageId == packageId }

    /** The companion can only start this. It can neither read nor change what is inside. */
    private fun opening(app: InstalledApp): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        // The identifier keeps one app's intent apart from another's.
        Shortcuts.intent(this, app.appId).setIdentifier(app.appId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun <T> checked(block: () -> T): T {
        if (!callers.isCompanion(Binder.getCallingUid())) {
            throw SecurityException("Only the platform's own companion can use this.")
        }
        return block()
    }
}
