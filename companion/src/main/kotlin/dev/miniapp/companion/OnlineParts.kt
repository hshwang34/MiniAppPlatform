package dev.miniapp.companion

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebView
import dev.miniapp.studio.KeystoreTokens
import dev.miniapp.studio.Pairing
import dev.miniapp.studio.Studio
import dev.miniapp.studio.demoBuilder
import dev.miniapp.studio.http.HttpBuilderDoor
import java.io.File
import okhttp3.OkHttp

/** What the online process of MiniApps holds, once for the whole process. */
// Only the application's context is kept, which lives as long as the process.
@SuppressLint("StaticFieldLeak")
object OnlineParts {
    private lateinit var context: Context

    /** Called when the process starts, before any screen or service of it. */
    fun start(context: Context) {
        use(context)
        // No page belongs in a process with internet access, and two processes can't share a WebView folder.
        WebView.disableWebView()
        // OkHttp gets its context from App Startup, which runs only in the main process.
        OkHttp.initialize(this.context)
    }

    private fun use(context: Context) {
        this.context = context.applicationContext
    }

    /** One for the whole process, so that an answer still arrives after Studio's screen was made again. */
    fun platform(context: Context): PlatformLink {
        use(context)
        return platform
    }

    fun studio(context: Context): Studio {
        use(context)
        return studio
    }

    private val platform by lazy { PlatformLink(context) }

    /** Made only when Studio opens. Fetching from an outside service has no use for it. */
    private val studio by lazy {
        val folder = File(context.filesDir, "studio")
        Studio(
            folder,
            Pairing(HttpBuilderDoor(), KeystoreTokens(context)),
            demoBuilder(context, File(folder, "demo")),
            PlatformInstaller(platform),
        )
    }
}
