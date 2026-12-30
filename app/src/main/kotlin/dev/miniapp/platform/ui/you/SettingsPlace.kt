package dev.miniapp.platform.ui.you

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Support
import dev.miniapp.platform.BuildConfig
import dev.miniapp.platform.ui.AccessRoute
import dev.miniapp.platform.ui.CommandRoute
import dev.miniapp.platform.ui.LicensesRoute
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.add.AddViewModel
import dev.miniapp.platform.ui.app.Failed
import dev.miniapp.platform.ui.back
import dev.miniapp.platform.ui.open
import dev.miniapp.platform.ui.studio.openAssistantSetUp
import dev.miniapp.screens.Frame
import dev.miniapp.screens.MineApp
import dev.miniapp.screens.Scrolling
import dev.miniapp.screens.SettingsActions
import dev.miniapp.screens.SettingsScreen
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@HiltViewModel
class SettingsViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    private val _apps = MutableStateFlow<List<MineApp>?>(null)
    /** Null until the first load. */
    val apps: StateFlow<List<MineApp>?> = _apps.asStateFlow()

    init {
        attemptLatest(gateway.version) { read() }
    }

    fun load() = attempt { read() }

    private suspend fun read() {
        _apps.value = gateway.apps().map { MineApp(it.appId, it.name, gateway.assistantAccess(it.appId).inWords()) }
    }
}

@Composable
fun SettingsPlace(navigation: NavController, add: AddViewModel, model: SettingsViewModel = hiltViewModel()) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val notAdded by add.problem.collectAsStateWithLifecycle()
    // Package files have no registered type, so the picker shows every file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) add.fromFile(file)
    }
    val checking by add.checking.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val now = apps ?: return Frame("Settings", navigation::back) {
        problem?.let {
            Scrolling {
                Failed(it) {
                    model.dismissProblem()
                    model.load()
                }
            }
        }
    }
    SettingsScreen(
        now,
        SettingsActions(
            back = navigation::back,
            access = { navigation.open(AccessRoute(it)) },
            setUp = { context.openAssistantSetUp() },
            licenses = { navigation.open(LicensesRoute) },
            // A person has no use for either.
            install = if (BuildConfig.DEBUG) ({ picker.launch(arrayOf("*/*")) }) else null,
            command = if (BuildConfig.DEBUG) ({ navigation.open(CommandRoute) }) else null,
        ),
    ) {
        ProblemCard(problem, model::dismissProblem)
        ProblemCard(notAdded, add::dismissProblem)
        if (checking) Support("Checking", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** Short enough to stand beside the app's name. */
internal fun AssistantAccess.inWords() = when {
    read && change -> "Reads and changes"
    read -> "Reads only"
    change -> "Changes only"
    else -> "Off"
}
