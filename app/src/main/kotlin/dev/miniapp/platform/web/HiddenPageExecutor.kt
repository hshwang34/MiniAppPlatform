package dev.miniapp.platform.web

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.ToolCall
import dev.miniapp.core.ToolExecutor
import dev.miniapp.platform.data.DiskAppFiles
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** Runs a tool in a WebView nobody sees, so the app does not have to be open. */
class HiddenPageExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: DiskAppFiles,
) : ToolExecutor {

    override suspend fun execute(call: ToolCall): JsonObject = withContext(Dispatchers.Main.immediate) {
        val app = call.session.app
        val page = MiniAppPage(
            context = context,
            appId = app.appId,
            folder = files.folder(app),
            // A new origin every time. Nothing a tool leaves in browser storage or sends to open pages
            // can reach the app's screen, which would get around confirmation.
            hostLabel = "tool-" + UUID.randomUUID(),
            handler = call,
            onStopped = call::fail,
        )
        var finished = false
        try {
            page.load()
            call.awaitResult().also { finished = true }
        } finally {
            page.close(stopCode = !finished)
        }
    }
}
