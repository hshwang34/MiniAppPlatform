package dev.miniapp.platform.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * How a notification's time reaches Android. This is the only place that knows which alarms are used, so the choice
 * can change without touching anything else.
 *
 * Two inexact alarms are set for each time. The first may come within ten minutes after it, which is close on a phone
 * that is awake, and Android holds it back while the phone sleeps. The second is let through while it sleeps, though
 * rarely and late. Whichever comes first shows the notification, and the other one finds nothing left to do, because
 * the saved row decides. No right to exact alarms is asked for: apps say "around 8".
 */
internal class Alarms(private val context: Context) {
    private val manager = context.getSystemService(AlarmManager::class.java)

    /** In place of the alarms that were set for the same app and id. */
    fun set(appId: String, id: String, atMillis: Long) {
        manager.setWindow(AlarmManager.RTC_WAKEUP, atMillis, WINDOW_MILLIS, intent(appId, id, AWAKE))
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent(appId, id, ASLEEP))
    }

    fun cancel(appId: String, id: String) {
        for (kind in listOf(AWAKE, ASLEEP)) {
            val intent = intent(appId, id, kind)
            manager.cancel(intent)
            intent.cancel()
        }
    }

    // The address makes one intent for each notification and kind. Otherwise the newest would replace all others.
    private fun intent(appId: String, id: String, kind: String) = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, DueReceiver::class.java).setData(address(appId, id, kind)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val WINDOW_MILLIS = 10 * 60 * 1000L
        private const val SCHEME = "miniapp-notification"
        private const val AWAKE = "awake"
        private const val ASLEEP = "asleep"
        private val appIdFormat = Regex("[0-9a-f]{32}")
        private val idFormat = Regex("[A-Za-z0-9_-]{1,64}")

        fun address(appId: String, id: String, kind: String): Uri =
            Uri.Builder().scheme(SCHEME).authority(appId).appendPath(id).fragment(kind).build()

        /** The app and the id that an alarm was set for, or null for anything that this class didn't write. */
        fun read(address: Uri?): Pair<String, String>? {
            if (address?.scheme != SCHEME) return null
            val appId = address.authority?.takeIf(appIdFormat::matches) ?: return null
            val id = address.pathSegments.singleOrNull()?.takeIf(idFormat::matches) ?: return null
            return appId to id
        }
    }
}
