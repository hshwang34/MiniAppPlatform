package dev.miniapp.platform.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Actor
import dev.miniapp.core.Gateway
import dev.miniapp.core.ReceiptSummary
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

@HiltViewModel
class ActivityViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    val receipts = MutableStateFlow<List<ReceiptSummary>?>(null)

    init {
        gateway.version.onEach { attempt { receipts.value = gateway.activity() } }.launchIn(viewModelScope)
    }

    fun undo(receipt: ReceiptSummary) {
        dismissProblem()
        attempt { gateway.undo(receipt.changeId) }
    }
}

@Composable
fun ActivityScreen(navigation: NavController, model: ActivityViewModel = hiltViewModel()) {
    val receipts by model.receipts.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val context = LocalContext.current

    PlatformScaffold("Activity", navigation, main = true) { padding ->
        // Outside the list, so it is visible however far down the person has scrolled.
        Column(Modifier.padding(horizontal = 16.dp)) { ProblemCard(problem, model::dismissProblem) }
        LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (receipts?.isEmpty() == true) item { Text("Changes will show up here.") }
            items(receipts.orEmpty(), key = { it.changeId }) { receipt ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(receipt.appName, style = MaterialTheme.typography.titleMedium)
                        for (change in receipt.changes) Text("${change.kind.verb(future = false)} ${change.typeTitle}")
                        val who = when (receipt.actor) {
                            Actor.TOUCH -> "In the app"
                            Actor.ASSISTANT -> "Assistant, with ${receipt.toolLabel}. You confirmed it"
                        }
                        val time = DateUtils.formatDateTime(
                            context, receipt.savedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME,
                        )
                        Text("$who · $time", style = MaterialTheme.typography.bodySmall)
                        if (receipt.undoneAt != null) Text("Undone")
                        else TextButton(onClick = { model.undo(receipt) }) { Text("Undo") }
                    }
                }
            }
        }
    }
}
