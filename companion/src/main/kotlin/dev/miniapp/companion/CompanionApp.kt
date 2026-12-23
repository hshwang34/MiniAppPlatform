package dev.miniapp.companion

import android.app.Application
import dev.miniapp.studio.KeystoreTokens
import dev.miniapp.studio.Pairing
import dev.miniapp.studio.Studio
import dev.miniapp.studio.demoBuilder
import dev.miniapp.studio.http.HttpBuilderDoor
import java.io.File

class CompanionApp : Application() {
    /** One for the whole app, so that an answer still arrives after Studio's screen was made again. */
    val platform by lazy { PlatformLink(this) }

    /** Made only when Studio opens. The assistant has no use for it. */
    val studio by lazy {
        val folder = File(filesDir, "studio")
        Studio(
            folder,
            Pairing(HttpBuilderDoor(), KeystoreTokens(this)),
            demoBuilder(this, File(folder, "demo")),
            PlatformInstaller(platform),
        )
    }
}
