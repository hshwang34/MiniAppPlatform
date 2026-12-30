package dev.miniapp.platform.ui.studio

import android.content.Context
import android.content.Intent
import androidx.core.app.ActivityOptionsCompat
import dev.miniapp.assistant.SetUpActivity
import dev.miniapp.assistant.door.Door

/**
 * Studio runs in the online process, because it needs the internet and the process that runs mini-apps must not have it
 * (D-096). Only the words that the person typed or picked for a new app are sent along. Studio puts them in its idea box
 * and sends nothing before the person does.
 *
 * @param change an app on Home whose chat is opened instead, so the person can say what to change. Studio knows which
 * chat made it. Only its ID and its name are sent.
 * @param goOn the key of an app that is still being made, as Studio told it. Its chat opens.
 */
internal fun Context.openStudio(words: String? = null, change: AppToChange? = null, goOn: String? = null) = openInPlace(
    studioIntent(change).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .apply { if (goOn != null) putExtra(EXTRA_GO_ON, goOn) }
        .apply { if (change == null && !words.isNullOrBlank()) putExtra(EXTRA_WORDS, words.take(MAX_WORDS)) },
)

/** @property packageId the ID in the app's package, which is the one that Studio knows. */
internal data class AppToChange(val packageId: String, val name: String)

/** Choosing the assistant. Back leads here again. */
internal fun Context.openAssistantSetUp() = openInPlace(Intent(this, SetUpActivity::class.java))

private fun Context.openInPlace(intent: Intent) = startActivity(
    // The bar there stands where the bar here stands, so the screen changes in place.
    intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION),
    ActivityOptionsCompat.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle(),
)

// Never the same intent as the one Studio was last opened with. For that one, Android would first show the picture
// it kept of Studio's last screen, which can be a chat that is over.
internal fun studioIntent(change: AppToChange? = null): Intent =
    Intent("dev.miniapp.action.STUDIO").setClassName(Door.PACKAGE, Door.STUDIO_CLASS).putExtra(EXTRA_MAKE, true).apply {
        if (change != null) putExtra(EXTRA_CHANGE, change.packageId).putExtra(
            EXTRA_CHANGE_NAME,
            change.name.take(MAX_NAME),
        )
    }

private const val EXTRA_WORDS = "words"
private const val MAX_WORDS = 500
private const val EXTRA_MAKE = "make"
private const val EXTRA_CHANGE = "change"
private const val EXTRA_GO_ON = "goOn"
private const val EXTRA_CHANGE_NAME = "changeName"
private const val MAX_NAME = 80
