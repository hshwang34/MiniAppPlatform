package dev.miniapp.platform.install

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.isOwnApp
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.platform.Shortcuts
import dev.miniapp.studio.door.IStudioDoor
import javax.inject.Inject
import kotlinx.coroutines.runBlocking

/** Answers Studio about one mini-app at a time. It never says which others there are. */
@AndroidEntryPoint
class StudioDoorService : Service() {
    @Inject lateinit var gateway: Gateway
    @Inject lateinit var draft: DraftOnHome

    override fun onBind(intent: Intent): IBinder = object : IStudioDoor.Stub() {
        override fun installed(packageId: String?): String? = checked {
            find(packageId)?.let { Door.json.encodeToString(it.forStudio()) }
        }

        override fun open(packageId: String?): PendingIntent? = checked { find(packageId)?.let(::opening) }

        override fun unfinished(app: String?) = checked { draft.tell(app) }
    }

    private fun find(packageId: String?): InstalledApp? =
        runBlocking { gateway.apps() }.find { it.packageId == packageId }

    /** Studio can only start this. It can neither read nor change what is inside. */
    private fun opening(app: InstalledApp): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        // The identifier keeps one app's intent apart from another's.
        Shortcuts.intent(this, app.appId).setIdentifier(app.appId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun <T> checked(block: () -> T): T {
        if (!isOwnApp(Binder.getCallingUid())) {
            throw SecurityException("Only MiniApps itself can use this.")
        }
        return block()
    }
}
