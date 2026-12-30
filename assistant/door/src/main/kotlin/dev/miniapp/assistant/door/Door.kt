package dev.miniapp.assistant.door

import android.os.Process
import kotlinx.serialization.json.Json

/**
 * Whether a call comes from MiniApps itself. Android gives the online part and the offline part one user ID, and every
 * other app another one. A web page is drawn under an ID of its own, so a page that took over its browser is refused.
 */
fun isOwnApp(caller: Int, own: Int = Process.myUid()): Boolean = caller == own

/** Names and limits that the online and the offline part of MiniApps have to agree on. */
object Door {
    // Not a constant, because the compiler would copy its value into libraries that have no test build of their own.
    val PACKAGE = "dev.miniapp.platform" + BuildConfig.TEST_SUFFIX

    /** Opens the list of changes. Any app may do that. */
    const val ACTION_ACTIVITY = "dev.miniapp.platform.ACTIVITY"
    const val MAIN_CLASS = "dev.miniapp.platform.MainActivity"

    /** Opens one of the platform's main places, whose name is in [EXTRA_PLACE]. Any app may do that. */
    const val ACTION_PLACE = "dev.miniapp.platform.PLACE"
    const val EXTRA_PLACE = "place"

    /** Studio, in the online part. */
    const val STUDIO_CLASS = "dev.miniapp.companion.StudioActivity"

    /** Longer inputs and answers are refused, because Android limits what fits through the door at once. */
    const val MAX_TEXT = 100_000

    /** Unknown fields are ignored, so that a small addition does not break an older app. */
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }
}
