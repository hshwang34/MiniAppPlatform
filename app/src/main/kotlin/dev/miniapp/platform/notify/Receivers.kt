package dev.miniapp.platform.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.core.Gateway
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.platform.logQuietly
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * An alarm for a notification has fired. Nothing is shown from here: the gateway looks at the saved rows and decides.
 * No other app can call this, and no code of the mini-app runs.
 */
@AndroidEntryPoint
class DueReceiver : BroadcastReceiver() {
    @Inject lateinit var gateway: Gateway
    @Inject @DoorScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val (appId, id) = Alarms.read(intent.data) ?: return
        val working = goAsync()
        scope.launch {
            try {
                gateway.notificationDue(appId, id)
            } catch (e: Exception) {
                logQuietly("DueReceiver", e)
                // The row stays, and the next start sets its alarm again.
            } finally {
                working.finish()
            }
        }
    }
}

/**
 * Android forgets every alarm when the phone restarts and when this app is updated, and a changed clock or time zone
 * moves what "8 in the evening" means. So the alarms are set again from the saved rows.
 */
@AndroidEntryPoint
class SetAgainReceiver : BroadcastReceiver() {
    @Inject lateinit var gateway: Gateway
    @Inject @DoorScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val working = goAsync()
        scope.launch {
            try {
                gateway.setNotificationsAgain()
            } catch (e: Exception) {
                logQuietly("SetAgainReceiver", e)
                // The next start of the app sets them.
            } finally {
                working.finish()
            }
        }
    }

    companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
