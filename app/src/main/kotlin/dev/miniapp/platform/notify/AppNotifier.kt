package dev.miniapp.platform.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.AppNotification
import dev.miniapp.core.Notifier
import dev.miniapp.core.visibleText
import dev.miniapp.platform.R
import dev.miniapp.platform.Shortcuts
import dev.miniapp.platform.data.KeptForApps
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android's question about notifications, asked for the whole of MiniApps and only once: at the first moment a
 * mini-app really schedules something, never at the first launch. The screen that is in front shows it.
 */
@Singleton
class NotificationPermission internal constructor(
    private val isGranted: () -> Boolean,
    private val asked: AskedBefore,
    private val waitMillis: Long = WAIT_MILLIS,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        { context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED },
        SavedAskedBefore(context),
    )

    /** Whether Android's question was shown before. It outlives the app's process. */
    internal interface AskedBefore {
        fun get(): Boolean
        fun set()
    }

    /** Set while Android's question should be on the screen. */
    internal val asking = MutableStateFlow<CompletableDeferred<Boolean>?>(null)

    val granted: Boolean get() = isGranted()

    /** False when the person said no, now or before, or when no screen is there to ask on. */
    internal suspend fun ask(): Boolean {
        if (granted) return true
        // Nobody is asked twice. The access screen says where to change it.
        if (asked.get() || asking.subscriptionCount.value == 0) return false
        val answer = CompletableDeferred<Boolean>()
        if (!asking.compareAndSet(null, answer)) return false
        // Noted before the answer: a question that was shown and left open was asked as well.
        asked.set()
        return try {
            withTimeoutOrNull(waitMillis) { answer.await() } == true
        } finally {
            asking.compareAndSet(answer, null)
        }
    }

    internal companion object {
        const val WAIT_MILLIS = 60_000L
    }
}

private class SavedAskedBefore(context: Context) : NotificationPermission.AskedBefore {
    private val saved = context.getSharedPreferences("notification-permission", Context.MODE_PRIVATE)
    override fun get() = saved.getBoolean(ASKED, false)
    override fun set() = saved.edit().putBoolean(ASKED, true).apply()

    private companion object {
        const val ASKED = "asked"
    }
}

/**
 * Android's side of the notifications that mini-apps schedule. It decides nothing: the gateway says what to set, take
 * back and show.
 *
 * What is shown is quiet and the platform's own, except for one line. Each app has a channel without sound that
 * doesn't pop up over other apps, and the person can raise it in Android's settings. The title is the app's name. The
 * line is marked private, so a locked phone that hides private notifications hides it. A tap opens the app, and none
 * of its code runs before that.
 */
@Singleton
class AppNotifier internal constructor(
    private val context: Context,
    private val permission: NotificationPermission,
    private val alarms: Alarms,
    private val zone: () -> ZoneId,
) : Notifier, KeptForApps {
    @Inject constructor(@ApplicationContext context: Context, permission: NotificationPermission) :
        this(context, permission, Alarms(context), ZoneId::systemDefault)

    private val manager = context.getSystemService(NotificationManager::class.java)

    /** The ids that alarms are set for, by app. The rows are gone when an app is removed, so they are noted here. */
    private val set = context.getSharedPreferences("notification-alarms", Context.MODE_PRIVATE)

    override suspend fun allowed(): Boolean {
        if (manager.areNotificationsEnabled()) return true
        // With the permission and still off, the person turned them off in Android's settings. That is not asked about.
        if (permission.granted) return false
        return permission.ask() && manager.areNotificationsEnabled()
    }

    override suspend fun schedule(notification: AppNotification) {
        note(notification.appId) { it + notification.id }
        alarms.set(notification.appId, notification.id, notification.nextAtMillis(zone()))
    }

    override suspend fun cancel(appId: String, id: String) {
        alarms.cancel(appId, id)
        note(appId) { it - id }
        manager.cancel(tag(appId, id), NOTICE_ID)
    }

    override suspend fun show(appName: String, notification: AppNotification) {
        val appId = notification.appId
        val name = visibleText(appName)
        // Made again every time, which also follows a new name of the app. The person's own settings for it stay.
        manager.createNotificationChannel(
            NotificationChannel(channel(appId), name, NotificationManager.IMPORTANCE_LOW).apply {
                description = "What this app scheduled"
                setShowBadge(false)
            },
        )
        val open = PendingIntent.getActivity(
            // The address makes one intent for each app. The extras alone would not.
            context,
            0,
            Shortcuts.intent(context, appId).setData(Uri.fromParts("miniapp", appId, null)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val hidden = Notification.Builder(context, channel(appId)).setSmallIcon(R.drawable.ic_app_notice)
            .setContentTitle("An app has a notification").build()
        val notice = Notification.Builder(context, channel(appId))
            .setSmallIcon(R.drawable.ic_app_notice)
            .setContentTitle(name)
            .setContentText(notification.text)
            .setStyle(Notification.BigTextStyle().bigText(notification.text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setLocalOnly(true)
            // The app wrote the line, and it can be about anything the person saved.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .build()
        manager.notify(tag(appId, notification.id), NOTICE_ID, notice)
    }

    /** Its alarms, what is shown and its channel, so that nothing of a removed app comes up later. */
    override suspend fun forget(appId: String) {
        for (id in set.getStringSet(appId, emptySet()).orEmpty()) alarms.cancel(appId, id)
        set.edit().remove(appId).apply()
        for (shown in manager.activeNotifications) {
            if (shown.id == NOTICE_ID && shown.tag?.startsWith("$appId/") == true) manager.cancel(shown.tag, NOTICE_ID)
        }
        manager.deleteNotificationChannel(channel(appId))
    }

    override suspend fun appIds(): Set<String> = set.all.keys +
        manager.notificationChannels.mapNotNull { appOf(it.id) } +
        manager.activeNotifications.filter { it.id == NOTICE_ID }.mapNotNull { it.tag?.substringBefore('/') }

    private fun note(appId: String, change: (Set<String>) -> Set<String>) = synchronized(set) {
        val next = change(set.getStringSet(appId, emptySet()).orEmpty().toSet())
        set.edit().apply { if (next.isEmpty()) remove(appId) else putStringSet(appId, next) }.apply()
    }

    companion object {
        /** Beside the ids of the notices about what the assistant changed. */
        const val NOTICE_ID = 3
        private const val CHANNEL_PREFIX = "app-"
        private val appIdFormat = Regex("[0-9a-f]{32}")

        fun channel(appId: String) = CHANNEL_PREFIX + appId

        fun tag(appId: String, id: String) = "$appId/$id"

        /** The app that a channel belongs to, or null for a channel of the platform itself. */
        fun appOf(channelId: String?): String? =
            channelId?.takeIf { it.startsWith(CHANNEL_PREFIX) }?.removePrefix(CHANNEL_PREFIX)?.takeIf(
                appIdFormat::matches,
            )
    }
}
