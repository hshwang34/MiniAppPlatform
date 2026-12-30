package dev.miniapp.platform.ui.first

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.design.Space
import dev.miniapp.platform.ui.app.Failed
import dev.miniapp.platform.ui.playground.PlaygroundArt
import dev.miniapp.screens.FirstActions
import dev.miniapp.screens.FirstBar
import dev.miniapp.screens.FirstScreen
import dev.miniapp.screens.FirstStep

/** @param making true once "Make it" was tapped. The screen stays as it is until the making chat has covered it. */
@Composable
fun FirstLaunch(
    model: FirstViewModel,
    making: Boolean,
    onTry: (String) -> Unit,
    onMake: (String?) -> Unit,
    onLeave: () -> Unit,
) {
    val words by model.state.collectAsStateWithLifecycle()
    val state = if (making) words.copy(making = true) else words
    val problem by model.problem.collectAsStateWithLifecycle()
    BackHandler(state.back() != null, model::back)
    Column {
        FirstBar(
            // "Make it" is the last part, whether it was reached by a tap on an idea or by the person's own words.
            when (state.step) {
                FirstStep.ARRIVE -> 1;
                FirstStep.GAP, FirstStep.IDEA -> 3;
                else -> 2
            },
            3,
            onLeave,
            out = if (state.added) "To Home" else "Skip",
        )
        if (state.pieces.isEmpty()) {
            problem?.let { Column(Modifier.padding(Space.L.dp)) { Failed(it) { model.load() } } }
            return@Column
        }
        Column(Modifier.weight(1f).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
            FirstScreen(
                state,
                FirstActions(
                    look = model::look,
                    open = { if (model.isIdea(it)) model.come(it) else onTry(it) },
                    search = model::search,
                    idea = { model.search(MISSING[it]) },
                    own = model::own,
                    describe = model::describe,
                    make = { onMake(if (state.step == FirstStep.IDEA) state.near?.words else state.words) },
                    home = onLeave,
                ),
                model.gallery,
            ) { id, _ ->
                state.pieces.find { it.id == id }?.let {
                    PlaygroundArt(id, it.name, it.words, named = true, model.pictures)
                }
            }
        }
    }
}
