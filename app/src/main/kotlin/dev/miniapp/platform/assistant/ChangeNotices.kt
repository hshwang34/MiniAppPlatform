package dev.miniapp.platform.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.Refusal
import dev.miniapp.core.SavedChanges
import dev.miniapp.core.asNotice
import dev.miniapp.platform.R
import dev.miniapp.platform.Shortcuts
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Tells the person what the assistant has just saved, with Undo. A quiet notification works over any app, needs
 * no right to draw over other apps, and stays when the assistant's panel has closed. Without the permission for
 * it, the change is still in Activity, and "undo that" still works.
 */
@Singleton
class ChangeNotices @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
    @DoorScope private val scope: CoroutineScope,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Changes by the assistant", NotificationManager.IMPORTANCE_LOW).apply {
                description = "What the assistant saved, with Undo"
                setShowBadge(false)
            },
        )
        // However something is undone, its notice must stop offering that.
        scope.launch { gateway.version.collect { removeUndone() } }
    }

    fun show(requestId: String, changes: List<SavedChanges>) {
        if (changes.isEmpty()) return
        post(requestId, "Saved by the assistant", changes.joinToString(". ") { it.inWords() }) {
            addAction(Notification.Action.Builder(null, "Undo", undoIntent(requestId)).setAuthenticationRequired(true).build())
        }
    }

    /** What was undone for the assistant. It has no button, because an undo can't be undone. */
    fun showUndone(changes: List<SavedChanges>) {
        val words = changes.asNotice(undone = true) { true }
        // Never a name that the assistant chose. It could use one twice, and the second notice would replace the first.
        post(UUID.randomUUID().toString(), "Undone", "${words.title}, ${words.place}", UNDONE_ID) {}
    }

    fun undo(requestId: String) = scope.launch {
        try {
            gateway.undoRequest(requestId)
            manager.cancel(requestId, ID)
        } catch (e: Refusal) {
            post(requestId, "Nothing was undone", e.message) {}
        } catch (_: Exception) {
            post(requestId, "Nothing was undone", "Something went wrong. You can try again in Activity.") {}
        }
    }

    private suspend fun removeUndone() {
        for (shown in manager.activeNotifications) {
            val requestId = shown.tag ?: continue
            if (shown.id == ID && gateway.savedBy(requestId).isEmpty()) manager.cancel(requestId, ID)
        }
    }

    private fun post(requestId: String, title: String, text: String, id: Int = ID, more: Notification.Builder.() -> Unit) {
        val open = PendingIntent.getActivity(
            context, 0, Shortcuts.activityIntent(context), PendingIntent.FLAG_IMMUTABLE,
        )
        val hidden = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_activity)
            .setContentTitle("The assistant changed something").build()
        val notice = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_activity)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setLocalOnly(true)
            .setTimeoutAfter(Gateway.UNDO_WITHIN_MILLIS)
            // The words can hold saved data, which a lock screen may not show.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .apply(more)
            .build()
        manager.notify(requestId, id, notice)
    }

    private fun undoIntent(requestId: String) = PendingIntent.getBroadcast(
        // The address makes one intent for each request. Otherwise the newest would replace all others.
        context, 0, Intent(context, UndoReceiver::class.java).setData(Uri.fromParts("undo", requestId, null)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
    )

    companion object {
        const val CHANNEL = "assistant-changes"
        const val ID = 1
        const val UNDONE_ID = 2

        /** The permission to ask for, or null when Android has none or the person has given it. */
        @SuppressLint("InlinedApi")
        fun missingPermission(context: Context): String? = Manifest.permission.POST_NOTIFICATIONS.takeIf {
            Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
    }
}

/** Undo on a notice. No other app can call it. */
@AndroidEntryPoint
class UndoReceiver : BroadcastReceiver() {
    @Inject lateinit var notices: ChangeNotices

    override fun onReceive(context: Context, intent: Intent) {
        val requestId = intent.data?.schemeSpecificPart ?: return
        val working = goAsync()
        notices.undo(requestId).invokeOnCompletion { working.finish() }
    }
}
