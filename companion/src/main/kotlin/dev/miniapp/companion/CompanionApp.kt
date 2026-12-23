package dev.miniapp.companion

import android.app.Application

class CompanionApp : Application() {
    /** One for the whole app, so that an answer still arrives after Studio's screen was made again. */
    val platform by lazy { PlatformLink(this) }
}
