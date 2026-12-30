package dev.miniapp.platform.ui.playground

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.visibleText
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.playground.Trials
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.add.AddViewModel
import dev.miniapp.platform.ui.app.ClockOn
import dev.miniapp.platform.ui.app.Page
import dev.miniapp.platform.ui.app.PageViewModel
import dev.miniapp.platform.ui.open
import dev.miniapp.screens.TryScreen
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** An app that isn't installed, or a fresh copy of one that is. */
@HiltViewModel
class TryViewModel @Inject constructor(
    private val gateway: Gateway,
    private val readyApps: ReadyApps,
    private val trials: Trials,
) : PageViewModel() {
    private val _name = MutableStateFlow("")
    val name: StateFlow<String> = _name.asStateFlow()
    private val _isNewer = MutableStateFlow(false)
    /** True if this version is newer than the one on the homepage. */
    val isNewer: StateFlow<Boolean> = _isNewer.asStateFlow()
    private val _installed = MutableStateFlow<InstalledApp?>(null)
    /** The same app on the homepage, if it is there. */
    val installed: StateFlow<InstalledApp?> = _installed.asStateFlow()

    override suspend fun prepare(id: String): Prepared {
        val ready = readyApps.find(id) ?: throw Refusal(RefusalCode.APP_NOT_FOUND, "This app isn't here any more.")
        _name.value = visibleText(ready.pkg.manifest.name)
        _installed.value = gateway.apps().find { it.packageId == id }
        _isNewer.value = installed.value?.let { it.versionCode < ready.pkg.manifest.versionCode } == true
        val trial = trials.start(ready.pkg)
        // A web address of its own, so nothing is shared with the installed app or with an earlier try.
        return Prepared(
            trial.session,
            trial.folder,
            profile = "trial",
            host = "trial-" + UUID.randomUUID(),
            trial.close,
        )
    }
}

@Composable
fun TryAppScreen(
    packageId: String,
    navigation: NavController,
    add: AddViewModel,
    model: TryViewModel = hiltViewModel(),
) {
    val name by model.name.collectAsStateWithLifecycle()
    val installed by model.installed.collectAsStateWithLifecycle()
    val isNewer by model.isNewer.collectAsStateWithLifecycle()
    val problem by add.problem.collectAsStateWithLifecycle()
    val checking by add.checking.collectAsStateWithLifecycle()
    var top by remember { mutableStateOf<Color?>(null) }
    top?.let { ClockOn(it) }
    TryScreen(
        name, onHome = installed != null, isNewer, onAdd = { add.fromPlayground(packageId) },
        onOpen = {
            installed?.let {
                navigation.open(AppRoute(it.appId))
            }
        }, ready = name.isNotEmpty(), problem, add::dismissProblem, checking,
        above = top ?: LocalPlatformColors.current.sheetInset,
    ) { Page(model, packageId, { start, _ -> top = start }) }
}
