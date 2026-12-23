package dev.miniapp.platform.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

/**
 * Studio lives in the companion app, because it needs the internet and this app must not have it (D-033).
 * Nothing is sent along.
 *
 * @return false when the companion app, or its Studio screen, isn't there.
 */
internal fun Context.openStudio(): Boolean = try {
    startActivity(studioIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

internal fun studioIntent(): Intent = Intent("dev.miniapp.action.STUDIO").setPackage("dev.miniapp.assistant")
