package dev.miniapp.platform.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.app.ActivityOptionsCompat
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp

/**
 * Studio lives in the companion app, because it needs the internet and this app must not have it (D-033).
 * Only the words that the person typed or picked for a new app are sent along. Studio puts them in its idea box and
 * sends nothing before the person does.
 *
 * @param companion what has the companion's name on this phone. Studio asks for the pairing code, so an app from
 * someone else that took the name must never be opened in its place.
 * @return false when the companion app, or its Studio screen, isn't there.
 */
internal fun Context.openStudio(words: String? = null, companion: OtherApp = OtherApp.find(this, Door.COMPANION_PACKAGE)): Boolean = try {
    if (companion == OtherApp.TRUSTED) startActivity(
        studioIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (!words.isNullOrBlank()) putExtra(EXTRA_WORDS, words.take(MAX_WORDS)) },
        // It looks like the same app, so nothing slides in.
        ActivityOptionsCompat.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle(),
    )
    companion == OtherApp.TRUSTED
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

internal fun studioIntent(): Intent = Intent("dev.miniapp.action.STUDIO").setPackage(Door.COMPANION_PACKAGE)

private const val EXTRA_WORDS = "words"
private const val MAX_WORDS = 500
