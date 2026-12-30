package dev.miniapp.platform.ui.command

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.miniapp.core.FoundItem
import dev.miniapp.core.FoundItems
import dev.miniapp.core.ToolInput
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.inputs
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.Panel
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.R
import dev.miniapp.platform.ui.ActivityRoute
import dev.miniapp.platform.ui.PlatformScaffold
import dev.miniapp.platform.ui.open
import dev.miniapp.platform.ui.question.ConfirmSheet
import dev.miniapp.platform.ui.question.Labelled
import dev.miniapp.screens.ChoiceChip
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.Tool as RoundButton

@Composable
fun CommandScreen(navigation: NavController, model: CommandViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun hideKeyboard() {
        focus.clearFocus()
        keyboard?.hide()
    }

    state.waiting?.let { ConfirmSheet(it, { model.confirm(it) }, { model.cancel(it) }) }
    PlatformScaffold(
        "Command",
        navigation,
        actions = { RoundButton(R.drawable.ic_activity, "Activity") { navigation.open(ActivityRoute) } },
    ) { padding ->
        LazyColumn(
            Modifier.testTag("command"),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(Space.M.dp),
        ) {
            if (state.apps?.isEmpty() == true) item { Text("Install an app first.") }
            item {
                Choices("App", state.apps.orEmpty(), { it.app.name }, { it.app.appId == state.appId }, !state.busy) {
                    model.chooseApp(it.app.appId)
                }
            }
            state.app?.let { app ->
                val (basic, own) = app.tools.partition { it.provider == ToolProvider.PLATFORM }
                for ((title, tools) in listOf("Basic tools" to basic, "Tools from ${app.app.name}" to own)) item {
                    Choices(title, tools, { it.label }, { it.name == state.toolName }, !state.busy) {
                        model.chooseTool(it.name)
                    }
                }
            }
            state.tool?.let { tool ->
                item { Text(tool.description) }
                items(tool.inputs.filter { it.name != FoundItems.CURSOR }) { input ->
                    InputField(input, state.typed[input.name].orEmpty()) { model.type(input.name, it) }
                }
                item {
                    MainButton(
                        if (state.busy) "Working…" else "Run",
                        onClick = {
                            hideKeyboard()
                            model.run()
                        },
                        enabled = !state.busy && state.waiting == null,
                    )
                }
            }
            item { ProblemCard(problem, model::dismissProblem) }
            state.result?.let { item { Panel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { Text(it) } } }
            state.found?.let { found ->
                items(found.items) { FoundCard(it, found, model::use) }
                found.nextCursor?.let { item { SmallButton("Next page", { model.run(it) }) } }
            }
        }
    }
}

@Composable
private fun <T> Choices(
    title: String,
    options: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    enabled: Boolean,
    onChoose: (T) -> Unit,
) {
    if (options.isEmpty()) return
    Heading(title, style = MaterialTheme.typography.titleSmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
        for (option in options) {
            ChoiceChip(label(option), selected(option), enabled) { onChoose(option) }
        }
    }
}

/** The item's text is the app's, so it gets the same separate boxes as a change preview. */
@Composable
private fun FoundCard(item: FoundItem, found: FoundItems, use: (FoundItem, String) -> Unit) {
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
            for (field in item.fields) {
                Labelled(field.name, field.text)
                if (field.moreCharacters > 0) Support("${field.moreCharacters} more characters are not shown.")
            }
            if (item.moreFields > 0) Support("${item.moreFields} more fields are not shown.")
            Row(horizontalArrangement = Arrangement.spacedBy(Space.S.dp)) {
                found.changeTool?.let { tool -> SmallButton("Change", { use(item, tool) }) }
                found.deleteTool?.let { tool -> SmallButton("Delete", { use(item, tool) }) }
            }
        }
    }
}

@Composable
private fun InputField(input: ToolInput, value: String, onChange: (String) -> Unit) {
    val hint = listOfNotNull(
        input.description,
        input.options.takeIf { it.isNotEmpty() }?.joinToString(prefix = "One of: "),
        "Optional".takeUnless { input.required },
    ).joinToString(" ")
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(input.label) },
        supportingText = { if (hint.isNotEmpty()) Text(hint) },
    )
}
