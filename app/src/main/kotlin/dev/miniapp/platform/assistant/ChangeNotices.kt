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
import android.os.Bundle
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
        // However something is undone, its notice must stop offering that. And none may still tell what was in an app
        // that is removed by now.
        scope.launch {
            gateway.version.collect {
                removeUndone()
                forgetRemoved()
            }
        }
    }

    fun show(requestId: String, changes: List<SavedChanges>) {
        if (changes.isEmpty()) return
        val said = changes.joinToString(". ") { it.inWords() }
        post(requestId, "Saved by the assistant", said, changes.map { it.appId }) {
            addAction(
                Notification.Action.Builder(null, "Undo", undoIntent(requestId)).setAuthenticationRequired(true)
                    .build(),
            )
        }
    }

    /** What was undone for the assistant. It has no button, because an undo can't be undone. */
    fun showUndone(changes: List<SavedChanges>) {
        val words = changes.asNotice(undone = true) { true }
        // Never a name that the assistant chose. It could use one twice, and the second notice would replace the first.
        post(
            UUID.randomUUID().toString(),
            "Undone",
            "${words.title}, ${words.place}",
            changes.map { it.appId },
            UNDONE_ID,
        ) {}
    }

    fun undo(requestId: String) = scope.launch {
        try {
            gateway.undoRequest(requestId)
            manager.cancel(requestId, ID)
        } catch (e: Refusal) {
            post(requestId, "Nothing was undone", e.message, gateway.savedBy(requestId).map { it.appId }) {}
        } catch (_: Exception) {
            post(requestId, "Nothing was undone", "Try again in Activity.", emptyList()) {}
        }
    }

    private suspend fun removeUndone() {
        for (shown in manager.activeNotifications) {
            val requestId = shown.tag ?: continue
            if (shown.id == ID && gateway.savedBy(requestId).isEmpty()) manager.cancel(requestId, ID)
        }
    }

    /** A notice about several apps goes on with the others. */
    private suspend fun forgetRemoved() {
        val installed = gateway.apps().map { it.appId }.toSet()
        for (shown in manager.activeNotifications) {
            val requestId = shown.tag ?: continue
            val apps = shown.notification.extras.getStringArray(APPS) ?: continue
            if (installed.containsAll(apps.asList())) continue
            manager.cancel(requestId, shown.id)
            if (shown.id == ID) show(requestId, gateway.savedBy(requestId))
        }
    }

    /** @param apps those that the words are about. */
    private fun post(
        requestId: String,
        title: String,
        text: String,
        apps: List<String>,
        id: Int = ID,
        more: Notification.Builder.() -> Unit,
    ) {
        val open = PendingIntent.getActivity(
            context,
            0,
            Shortcuts.activityIntent(context),
            PendingIntent.FLAG_IMMUTABLE,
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
            .addExtras(Bundle().apply { putStringArray(APPS, apps.toTypedArray()) })
            .apply(more)
            .build()
        manager.notify(requestId, id, notice)
    }

    private fun undoIntent(requestId: String) = PendingIntent.getBroadcast(
        // The address makes one intent for each request. Otherwise the newest would replace all others.
        context,
        0,
        Intent(context, UndoReceiver::class.java).setData(Uri.fromParts("undo", requestId, null)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
    )

    companion object {
        const val CHANNEL = "assistant-changes"
        const val ID = 1
        const val UNDONE_ID = 2
        private const val APPS = "dev.miniapp.platform.APPS"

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
