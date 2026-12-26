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
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Support
import dev.miniapp.platform.BuildConfig
import dev.miniapp.screens.Frame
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

/** What was saved in the last seven days, by the person and by the assistant. What was undone doesn't count. */
internal data class Week(val byYou: Int, val byAssistant: Int, /** The history is full, so some of the week may be missing. */ val orMore: Boolean)

internal fun week(history: List<ReceiptSummary>, today: LocalDate, zone: ZoneId): Week {
    val first = today.minusDays(6)
    fun day(receipt: ReceiptSummary) = Instant.ofEpochMilli(receipt.savedAt).atZone(zone).toLocalDate()
    val saved = history.filter { it.undoneAt == null && ChronoUnit.DAYS.between(first, day(it)) in 0..6 }
    val (you, assistant) = saved.partition { it.actor == Actor.TOUCH }
    // The history holds a limited number of changes. If its oldest one is from this week, some may be missing.
    val oldest = history.minByOrNull { it.savedAt }?.let(::day)
    return Week(you.sumOf { it.changes.size }, assistant.sumOf { it.changes.size }, history.size >= Gateway.MAX_HISTORY && oldest != null && oldest >= first)
}

/** Short enough to stand beside the app's name. */
internal fun AssistantAccess.inWords() = when {
    read && change -> "Reads and changes"
    read -> "Reads only"
    change -> "Changes only"
    else -> "Off"
}

@HiltViewModel
class YouViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    val state = MutableStateFlow<MineState?>(null)

    init {
        gateway.version.onEach { load() }.launchIn(viewModelScope)
    }

    /** Also when the screen comes back, because the days move on. */
    fun load() = attempt {
        val week = week(gateway.activity(), LocalDate.now(), ZoneId.systemDefault())
        state.value = MineState(
            week.byYou, week.byAssistant,
            gateway.apps().map { MineApp(it.appId, it.name, gateway.assistantAccess(it.appId).inWords()) },
            week.orMore,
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
    LifecycleResumeEffect(Unit) {
        model.load()
        onPauseOrDispose {}
    }
    val now = state ?: return Frame(if (isShort()) "" else "You", bar = true) { problem?.let { Scrolling { Failed(it) { model.dismissProblem(); model.load() } } } }
    MineScreen(
        now,
        MineActions(
            history = { navigation.open(ActivityRoute) }, access = { navigation.open(AccessRoute(it)) },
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
