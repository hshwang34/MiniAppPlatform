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
internal fun Context.openStudio(words: String? = null, companion: OtherApp = companion()): Boolean =
    openInCompanion(studioIntent().apply { if (!words.isNullOrBlank()) putExtra(EXTRA_WORDS, words.take(MAX_WORDS)) }, companion)

/** The assistant is in the companion app as well, and so is choosing it and who answers. */
internal fun Context.openAssistantSetUp(companion: OtherApp = companion()): Boolean =
    openInCompanion(Intent().setClassName(Door.COMPANION_PACKAGE, Door.SET_UP_CLASS), companion)

internal fun Context.companion(): OtherApp = OtherApp.find(this, Door.COMPANION_PACKAGE)

private fun Context.openInCompanion(intent: Intent, companion: OtherApp): Boolean = try {
    if (companion == OtherApp.TRUSTED) startActivity(
        // The bar there stands where the bar here stands, so the screen changes in place. Android moves a whole
        // other app in from the side unless it is told not to.
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        // It looks like the same app, so nothing slides in.
        ActivityOptionsCompat.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle(),
    )
    companion == OtherApp.TRUSTED
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

// Never the same intent as the one Studio was last opened with. For that one, Android would first show the picture
// it kept of Studio's last screen, which can be a chat that is over.
internal fun studioIntent(): Intent = Intent("dev.miniapp.action.STUDIO").setPackage(Door.COMPANION_PACKAGE).putExtra(EXTRA_MAKE, true)

private const val EXTRA_WORDS = "words"
private const val MAX_WORDS = 500
private const val EXTRA_MAKE = "make"
