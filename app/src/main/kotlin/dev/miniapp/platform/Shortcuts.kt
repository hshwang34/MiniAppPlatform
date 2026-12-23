package dev.miniapp.platform

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.miniapp.core.InstalledApp

/** Home screen shortcuts. They carry only the app's random id, which means nothing outside this phone. */
object Shortcuts {
    private const val ACTION_OPEN = "dev.miniapp.platform.OPEN"
    private const val ACTION_ACTIVITY = "dev.miniapp.platform.ACTIVITY"
    private const val EXTRA_APP_ID = "appId"
    private val appIdFormat = Regex("[0-9a-f]{32}")

    fun intent(context: Context, appId: String): Intent = Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN)
        .putExtra(EXTRA_APP_ID, appId)

    fun activityIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction(ACTION_ACTIVITY)

    /** Any app can ask for this too. It only opens a screen of the platform. */
    fun asksForActivity(intent: Intent) = intent.action == ACTION_ACTIVITY

    /**
     * Any app on the phone can send this intent, so the id is only a request to open a screen. The
     * gateway then checks that the app is installed.
     */
    fun requestedAppId(intent: Intent): String? = intent.takeIf { it.action == ACTION_OPEN }
        ?.getStringExtra(EXTRA_APP_ID)?.takeIf(appIdFormat::matches)

    /** Returns false when the home screen can't add shortcuts. */
    fun requestPin(context: Context, app: InstalledApp): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val shortcut = ShortcutInfoCompat.Builder(context, app.appId)
            .setShortLabel(app.name)
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent(context, app.appId))
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }
}
