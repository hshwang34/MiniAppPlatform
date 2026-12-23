package dev.miniapp.platform.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.AppSession
import dev.miniapp.core.Gateway
import dev.miniapp.core.ScreenBridge
import dev.miniapp.design.IconAction
import dev.miniapp.design.MainButton
import dev.miniapp.design.Space
import dev.miniapp.platform.R
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.web.MiniAppPage
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

class OpenApp(val session: AppSession, val page: MiniAppPage)

@HiltViewModel
class AppViewModel @Inject constructor(
    private val gateway: Gateway,
    private val files: DiskAppFiles,
) : PlatformViewModel() {
    val open = MutableStateFlow<OpenApp?>(null)
    val stopped = MutableStateFlow<String?>(null)

    private var opening: Job? = null

    fun open(appId: String, activity: Context) {
        close()
        stopped.value = null
        dismissProblem()
        opening = attempt { start(appId, activity) }
    }

    private suspend fun start(appId: String, activity: Context) {
        val session = gateway.openScreen(appId)
        val page = MiniAppPage.open(
            context = activity,
            appId = appId,
            folder = files.folder(session.app),
            hostLabel = appId,
            handler = ScreenBridge(session),
            onStopped = {
                close()
                stopped.value = it
            },
        )
        open.value = OpenApp(session, page)
        page.load()
    }

    fun close() {
        opening?.cancel()
        val app = open.value ?: return
        open.value = null
        app.session.close()
        app.page.close()
    }

    override fun onCleared() = close()
}

@Composable
fun AppScreen(appId: String, navigation: NavController, model: AppViewModel = hiltViewModel()) {
    val open by model.open.collectAsStateWithLifecycle()
    val stopped by model.stopped.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val activity = LocalContext.current

    // The page belongs to the activity's context, so it lives only as long as this screen.
    LaunchedEffect(appId) { model.open(appId, activity) }
    DisposableEffect(appId) { onDispose(model::close) }

    PlatformScaffold(
        title = open?.session?.app?.name.orEmpty(),
        navigation = navigation,
        actions = {
            val name = open?.session?.app?.name ?: "this mini-app"
            IconAction(R.drawable.ic_access, "Access for $name") { navigation.open(AccessRoute(appId)) }
        },
    ) { padding ->
        val app = open
        val message = stopped ?: problem
        when {
            message != null -> Column(Modifier.padding(padding), Arrangement.spacedBy(Space.L.dp)) {
                Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                MainButton("Try again", onClick = { model.open(appId, activity) })
            }
            app == null -> CircularProgressIndicator(
                Modifier.padding(padding).semantics { contentDescription = "Opening" },
            )
            else -> key(app) { AndroidView(factory = { app.page.view }, modifier = Modifier.fillMaxSize()) }
        }
    }
}
