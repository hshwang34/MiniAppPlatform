package dev.miniapp.platform.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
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
import dev.miniapp.design.ChoiceChip
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

@HiltViewModel
class ActivityViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    val apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val receipts = MutableStateFlow<List<ReceiptSummary>?>(null)

    /**
     * Null shows every app, newest first. Showing one app always lists its whole history, so another app
     * that saves a lot can't hide it.
     */
    val shownApp = MutableStateFlow<String?>(null)

    init {
        combine(gateway.version, shownApp) { _, appId -> appId }.onEach { appId ->
            attempt {
                apps.value = gateway.apps()
                val latest = gateway.activity(appId)
                if (shownApp.value == appId) receipts.value = latest
            }
        }.launchIn(viewModelScope)
    }

    fun show(appId: String?) {
        shownApp.value = appId
    }

    fun undo(receipt: ReceiptSummary) {
        dismissProblem()
        attempt { gateway.undo(receipt.changeId) }
    }
}

@Composable
fun ActivityScreen(navigation: NavController, model: ActivityViewModel = hiltViewModel()) {
    val receipts by model.receipts.collectAsStateWithLifecycle()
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
            if (receipts?.isEmpty() == true) item {
                Text("No changes yet. Anything you or the assistant saves shows up here, with Undo.")
            }
            items(receipts.orEmpty(), key = { it.changeId }) { receipt ->
                val time = DateUtils.formatDateTime(
                    context, receipt.savedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME,
                )
                Entry(receipt, time) { model.undo(receipt) }
                HorizontalDivider()
            }
            if (shownApp == null && receipts.orEmpty().size >= Gateway.MAX_HISTORY) {
                item { Text("Older changes are not shown here. Choose an app to see all of its changes.") }
            }
        }
    }
}

@Composable
private fun Entry(receipt: ReceiptSummary, time: String, onUndo: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(vertical = Space.M.dp),
    verticalArrangement = Arrangement.spacedBy(Space.XS.dp),
) {
    val changes = receipt.changes.map { "${it.kind.verb(future = false)} ${it.typeTitle}" }
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        for (change in changes) Text(change, style = MaterialTheme.typography.titleSmall)
        Text(receipt.appName)
        val who = when (receipt.actor) {
            Actor.TOUCH -> "By you, in the app"
            Actor.ASSISTANT -> "By the assistant. You approved it"
        }
        Support("$who · $time")
        receipt.tool?.let { Support(it.describe(receipt.appName)) }
    }
    if (receipt.undoneAt != null) Text("Undone")
    else SmallButton("Undo", onUndo, "Undo. ${changes.first()}, ${receipt.appName}")
}
