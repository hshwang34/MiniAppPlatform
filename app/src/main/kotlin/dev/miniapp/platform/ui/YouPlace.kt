package dev.miniapp.platform.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Actor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Support
import dev.miniapp.platform.BuildConfig
import dev.miniapp.screens.Frame
import dev.miniapp.screens.Measure
import dev.miniapp.screens.MineActions
import dev.miniapp.screens.MineApp
import dev.miniapp.screens.MineScreen
import dev.miniapp.screens.MineState
import dev.miniapp.screens.Scrolling
import dev.miniapp.screens.isShort
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/** What was saved on each of the last seven days, counted from the history. What was undone doesn't count. */
internal fun measures(history: List<ReceiptSummary>, today: LocalDate, zone: ZoneId): List<Measure> {
    val first = today.minusDays(6)
    val days = history.filter { it.undoneAt == null }.groupBy { it.actor == Actor.TOUCH }.mapValues { (_, saved) ->
        val counts = MutableList(7) { 0 }
        for (receipt in saved) {
            val day = ChronoUnit.DAYS.between(first, Instant.ofEpochMilli(receipt.savedAt).atZone(zone).toLocalDate())
            if (day in 0..6) counts[day.toInt()] += receipt.changes.size
        }
        counts
    }
    // The history holds a limited number of changes. If its oldest one is from this week, some may be missing.
    val oldest = history.minOfOrNull { it.savedAt }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    val note = if (history.size >= Gateway.MAX_HISTORY && oldest != null && oldest >= first) "The latest ${Gateway.MAX_HISTORY} saves" else "The last 7 days"
    return listOf(true to "by you", false to "by the assistant").mapNotNull { (touch, who) ->
        days[touch]?.takeIf { it.sum() > 0 }?.let { Measure("${if (it.sum() == 1) "change" else "changes"} $who", it.sum(), it, note) }
    }
}

internal fun AssistantAccess.inWords() = when {
    read && change -> "Can read and make changes"
    read -> "Can read"
    change -> "Can make changes, not read"
    else -> "No access"
}

@HiltViewModel
class YouViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    val state = MutableStateFlow<MineState?>(null)

    init {
        gateway.version.onEach { load() }.launchIn(viewModelScope)
    }

    /** Also when the screen comes back, because the days move on. */
    fun load() = attempt {
        state.value = MineState(
            measures(gateway.activity(), LocalDate.now(), ZoneId.systemDefault()),
            gateway.apps().map { MineApp(it.appId, it.name, gateway.assistantAccess(it.appId).inWords()) },
        )
    }
}

@Composable
fun YouPlace(navigation: NavController, add: AddViewModel, model: YouViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val notAdded by add.problem.collectAsStateWithLifecycle()
    // Package files have no registered type, so the picker shows every file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) add.fromFile(file)
    }
    val checking by add.checking.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var canSetUp by remember { mutableStateOf(context.companion() == OtherApp.TRUSTED) }
    LifecycleResumeEffect(Unit) {
        canSetUp = context.companion() == OtherApp.TRUSTED
        model.load()
        onPauseOrDispose {}
    }
    val now = state ?: return Frame(if (isShort()) "" else "You", bar = true) { problem?.let { Scrolling { Failed(it) { model.dismissProblem(); model.load() } } } }
    MineScreen(
        now,
        MineActions(
            history = { navigation.open(ActivityRoute) }, access = { navigation.open(AccessRoute(it)) },
            setUp = if (canSetUp) ({ if (!context.openAssistantSetUp()) canSetUp = false }) else null,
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
