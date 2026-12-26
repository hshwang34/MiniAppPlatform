package dev.miniapp.platform.ui

import android.content.Context
import android.content.Intent
import androidx.core.app.ActivityOptionsCompat
import dev.miniapp.assistant.door.Door

/**
 * Studio runs in the online process, because it needs the internet and the process that runs mini-apps must not have it
 * (D-096). Only the words that the person typed or picked for a new app are sent along. Studio puts them in its idea box
 * and sends nothing before the person does.
 */
internal fun Context.openStudio(words: String? = null) = openOnline(
    studioIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .apply { if (!words.isNullOrBlank()) putExtra(EXTRA_WORDS, words.take(MAX_WORDS)) },
)

/** The assistant is in the online process as well, and so is choosing it and who answers. Back leads here again. */
internal fun Context.openAssistantSetUp() = openOnline(Intent().setClassName(Door.PACKAGE, Door.SET_UP_CLASS))

private fun Context.openOnline(intent: Intent) = startActivity(
    // The bar there stands where the bar here stands, so the screen changes in place.
    intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION),
    ActivityOptionsCompat.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle(),
)

// Never the same intent as the one Studio was last opened with. For that one, Android would first show the picture
// it kept of Studio's last screen, which can be a chat that is over.
internal fun studioIntent(): Intent =
    Intent("dev.miniapp.action.STUDIO").setClassName(Door.PACKAGE, Door.STUDIO_CLASS).putExtra(EXTRA_MAKE, true)

private const val EXTRA_WORDS = "words"
private const val MAX_WORDS = 500
private const val EXTRA_MAKE = "make"
