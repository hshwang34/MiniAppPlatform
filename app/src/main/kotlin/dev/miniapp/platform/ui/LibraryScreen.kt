package dev.miniapp.platform.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PackageReader
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.platform.Shortcuts
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext

@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
    private val reader: PackageReader,
) : PlatformViewModel() {
    /** Null until the first load. */
    val apps = MutableStateFlow<List<InstalledApp>?>(null)
    val installing = MutableStateFlow(false)

    init {
        gateway.version.onEach { attempt { apps.value = gateway.apps() } }.launchIn(viewModelScope)
    }

    fun install(file: Uri) {
        if (installing.value) return
        installing.value = true
        dismissProblem()
        attempt {
            try {
                val pkg = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(file) ?: throw IOException("No file")
                    input.use(reader::read)
                }
                gateway.install(pkg)
            } finally {
                installing.value = false
            }
        }
    }

    fun addShortcut(app: InstalledApp) = attempt {
        if (!Shortcuts.requestPin(context, app)) throw Refusal(
            RefusalCode.PHONE_UNSUPPORTED,
            "Your home screen app doesn't support shortcuts.",
        )
    }
}

@Composable
fun LibraryScreen(navigation: NavController, model: LibraryViewModel = hiltViewModel()) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val installing by model.installing.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    // Package files have no registered type, so the picker shows every file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) model.install(file)
    }

    PlatformScaffold("Library", navigation, main = true) { padding ->
        LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Button(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !installing) {
                    Text(if (installing) "Installing…" else "Install")
                }
            }
            item { ProblemCard(problem, model::dismissProblem) }
            if (apps?.isEmpty() == true) {
                item { Text("No mini-apps yet. Tap Install and choose a .miniapp file.") }
            }
            items(apps.orEmpty(), key = { it.appId }) { app ->
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        app.name,
                        Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text("Version ${app.version}", Modifier.padding(horizontal = 16.dp))
                    Row(Modifier.padding(horizontal = 4.dp)) {
                        TextButton(onClick = { navigation.navigate(AppRoute(app.appId)) }) { Text("Open") }
                        TextButton(onClick = { navigation.navigate(AccessRoute(app.appId)) }) { Text("Access") }
                        TextButton(onClick = { model.addShortcut(app) }) { Text("Add to home") }
                    }
                }
            }
        }
    }
}
