package dev.miniapp.platform.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp

/**
 * Studio lives in the companion app, because it needs the internet and this app must not have it (D-033).
 * Nothing is sent along.
 *
 * @param companion what has the companion's name on this phone. Studio asks for the pairing code, so an app from
 * someone else that took the name must never be opened in its place.
 * @return false when the companion app, or its Studio screen, isn't there.
 */
internal fun Context.openStudio(companion: OtherApp = OtherApp.find(this, Door.COMPANION_PACKAGE)): Boolean = try {
    if (companion == OtherApp.TRUSTED) startActivity(studioIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    companion == OtherApp.TRUSTED
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

internal fun studioIntent(): Intent = Intent("dev.miniapp.action.STUDIO").setPackage(Door.COMPANION_PACKAGE)
