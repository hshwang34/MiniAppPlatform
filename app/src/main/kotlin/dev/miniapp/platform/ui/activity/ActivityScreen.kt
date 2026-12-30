package dev.miniapp.platform.ui.activity

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Actor
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.SavedChange
import dev.miniapp.core.quoted
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.ui.PlatformScaffold
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.question.describe
import dev.miniapp.platform.ui.question.verb
import dev.miniapp.screens.ChoiceChip
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.TextAndAction
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@HiltViewModel
class ActivityViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val apps: StateFlow<List<InstalledApp>> = _apps.asStateFlow()
    private val _requests = MutableStateFlow<List<List<ReceiptSummary>>?>(null)
    /** Changes that are undone together are listed together. */
    val requests: StateFlow<List<List<ReceiptSummary>>?> = _requests.asStateFlow()

    private val _shownApp = MutableStateFlow<String?>(null)
    /**
     * Null shows every app, newest first. Showing one app always lists its whole history, so another app
     * that saves a lot can't hide it.
     */
    val shownApp: StateFlow<String?> = _shownApp.asStateFlow()

    init {
        attemptLatest(combine(gateway.version, shownApp) { _, appId -> appId }) { appId ->
            _apps.value = gateway.apps()
            val latest = gateway.activityByRequest(appId)
            if (shownApp.value == appId) _requests.value = latest
        }
    }

    /** What each change was about, by its ID. Read only for what is on the screen, because the history can be long. */
    val names = mutableStateMapOf<String, List<SavedChange>>()

    fun name(receipts: List<ReceiptSummary>) = viewModelScope.launch {
        for (receipt in receipts) if (receipt.changeId !in names) try {
            names[receipt.changeId] = gateway.savedAs(receipt.changeId).changes
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // For example because the app is gone. The kind of item is still there to read.
        }
    }

    fun show(appId: String?) {
        _shownApp.value = appId
    }

    fun undo(receipt: ReceiptSummary) {
        dismissProblem()
        attempt { gateway.undo(receipt.changeId) }
    }
}

/**
 * For example "Added Entry “Walk”". The name helps to find the change that should be undone.
 *
 * @param date how a day is written on this phone. A name that is a date as apps save it, such as 2026-12-25, is shown
 * that way. Only here: what is saved, and what an undo looks for, stays as it is.
 */
internal fun ReceiptSummary.inWords(
    names: List<SavedChange>?,
    date: (LocalDate) -> String = LocalDate::toString,
): List<String> = changes.mapIndexed { i, change ->
    val name = names?.takeIf { it.size == changes.size }?.get(i)?.name
    "${change.kind.verb(future = false)} ${change.typeTitle}" + if (name == null) "" else " ${quoted(
        savedDay(name)?.let(date) ?: name,
    )}"
}

private val SAVED_DAY = Regex("\\d{4}-\\d{2}-\\d{2}")

/** The day that a name stands for, if it is nothing but a date. */
internal fun savedDay(name: String): LocalDate? = if (!SAVED_DAY.matches(name)) null else try {
    LocalDate.parse(name)
} catch (_: DateTimeParseException) {
    // Four digits and two pairs that are no day, such as a 13th month. It stays as it was written.
    null
}

/** "Dec 25" in the phone's own order and language, and with the year when it is not this one. */
private fun phoneDate(context: Context, day: LocalDate): String = DateUtils.formatDateTime(
    context,
    day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH,
)

@Composable
fun ActivityScreen(navigation: NavController, model: ActivityViewModel = hiltViewModel()) {
    val requests by model.requests.collectAsStateWithLifecycle()
    val apps by model.apps.collectAsStateWithLifecycle()
    val shownApp by model.shownApp.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val context = LocalContext.current

    PlatformScaffold("Activity", navigation) { padding ->
        // Outside the list, so it is visible however far down the person has scrolled.
        Column(Modifier.padding(horizontal = Space.L.dp)) {
            ProblemCard(problem, model::dismissProblem)
            if (apps.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
                    ChoiceChip("All apps", shownApp == null) { model.show(null) }
                    for (app in apps) ChoiceChip(app.name, shownApp == app.appId) { model.show(app.appId) }
                }
            }
        }
        LazyColumn(contentPadding = padding) {
            if (requests?.isEmpty() == true) item {
                Text("No changes yet. Saves show up here, with Undo.")
            }
            items(requests.orEmpty(), key = { it.first().changeId }) { request ->
                val time = DateUtils.formatDateTime(
                    context,
                    request.first().savedAt,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME,
                )
                LaunchedEffect(request.map { it.changeId }) { model.name(request) }
                Entry(request, time, { it.inWords(model.names[it.changeId]) { day -> phoneDate(context, day) } }) {
                    model.undo(it)
                }
                HorizontalDivider()
            }
            if (shownApp == null && requests.orEmpty().sumOf { it.size } >= Gateway.MAX_HISTORY) {
                item { Text("Older changes aren't shown. Pick an app to see all of its changes.") }
            }
        }
    }
}

/** @param request everything that is undone together, newest first. */
@Composable
private fun Entry(
    request: List<ReceiptSummary>,
    time: String,
    changes: (ReceiptSummary) -> List<String>,
    onUndo: (ReceiptSummary) -> Unit,
) {
    val newest = request.first()
    val left = request.filter { it.undoneAt == null }
    TextAndAction(
        Modifier.fillMaxWidth().padding(vertical = Space.M.dp),
        action = if (left.isEmpty()) null else (
            {
                SmallButton(
                    if (left.size == 1) "Undo" else "Undo all ${left.size}",
                    { onUndo(left.first()) },
                    "Undo. ${changes(left.first()).first()}, ${left.first().appName}" +
                        if (left.size == 1) "" else ", and ${left.size - 1} more from the same request",
                )
            }
            ),
    ) {
        for (receipt in request) Column(Modifier.semantics(mergeDescendants = true) {}) {
            for (change in changes(receipt)) Text(
                change,
                style = MaterialTheme.typography.titleSmall,
                textDecoration = if (receipt.undoneAt != null) TextDecoration.LineThrough else null,
            )
            Text(receipt.appName)
            receipt.tool?.let { Support(it.describe(receipt.appName)) }
            if (receipt.undoneAt != null) Text("Undone")
        }
        val who = when {
            newest.actor == Actor.TOUCH -> "By you, in the app"
            newest.requestId != null -> "By the assistant"
            // Run by hand in Command, or saved before requests were recorded.
            else -> "With the assistant's tools"
        }
        Support("$who · $time")
    }
}
