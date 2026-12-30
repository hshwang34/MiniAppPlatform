package dev.miniapp.platform.ui.first

import android.content.Context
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
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.visibleText
import dev.miniapp.design.Space
import dev.miniapp.platform.playground.IDEAS
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.playground.closest
import dev.miniapp.platform.playground.ideasBeside
import dev.miniapp.platform.ui.GalleryPictures
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.PlaygroundArt
import dev.miniapp.platform.ui.app.Failed
import dev.miniapp.screens.FirstActions
import dev.miniapp.screens.FirstBar
import dev.miniapp.screens.FirstScreen
import dev.miniapp.screens.FirstState
import dev.miniapp.screens.FirstStep
import dev.miniapp.screens.GalleryState
import dev.miniapp.screens.Piece
import dev.miniapp.screens.WORDS_TO_MAKE
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What a new person might miss. None of the apps or ideas is about these. */
private val MISSING = listOf("Who walked the dog", "Which lightbulb fits where", "When the bins go out")

/** How tall each picture is for a width of 1, one after another. */
private val TALL = listOf(1.2f, 0.95f, 1.05f, 1.25f, 1.1f, 0.95f, 1.1f)

/**
 * The first launch: a gallery of real apps and of ideas, and the way to making one's own. It ends there. Sharing an
 * app with others doesn't exist yet, so nothing here speaks of it.
 */
@HiltViewModel
class FirstViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val gateway: Gateway,
    private val readyApps: ReadyApps,
    val pictures: GalleryPictures,
) : PlatformViewModel() {
    private val seen = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private val _isFirst = MutableStateFlow<Boolean?>(null)
    /** Null until it is known. Someone who already has apps is not new. */
    val isFirst: StateFlow<Boolean?> = _isFirst.asStateFlow()
    private val _state = MutableStateFlow(FirstState(FirstStep.ARRIVE, emptyList(), MISSING))
    val state: StateFlow<FirstState> = _state.asStateFlow()
    val gallery = GalleryState(IDEAS.map { it.idea.id }.toSet())

    /** What a search looks in for the apps that can be tried, by package ID. */
    private var searched = emptyMap<String, String>()

    init {
        viewModelScope.launch {
            _isFirst.value = try {
                !seen.getBoolean(DONE, false) && gateway.apps().isEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Home says what is wrong, and the gallery can't.
                false
            }
            if (isFirst.value == true) load()
        }
    }

    fun load() = attempt {
        dismissProblem()
        val ready = readyApps.all()
        searched = ready.associate { it.pkg.manifest.id to it.searched }
        val pieces = ideasBeside(ready.map { it.pkg.manifest.name }).map { it.id to Pair(it.name, it.words) }.toMutableList()
        // In the middle column, where the first ones are seen.
        ready.forEachIndexed { i, app ->
            pieces.add((1 + 3 * i).coerceAtMost(pieces.size), app.pkg.manifest.id to Pair(visibleText(app.pkg.manifest.name), app.words?.let(::visibleText).orEmpty()))
        }
        _state.update {
            it.copy(pieces = pieces.mapIndexed { i, (id, about) -> Piece(id, about.first, null, about.second, TALL[i % TALL.size]) })
        }
    }

    fun back() = _state.update { it.copy(step = it.back() ?: it.step) }

    fun look() = _state.update { it.copy(step = FirstStep.LOOK) }

    fun isIdea(id: String) = IDEAS.any { it.idea.id == id }

    fun come(idea: String) = _state.update { now -> now.copy(step = FirstStep.IDEA, near = now.pieces.find { it.id == idea }) }

    /** Of two that fit equally well, the one that can be tried comes before one that would have to be made. */
    private fun FirstState.closest(text: String) = pieces.closest(text, { searched[it.id] ?: "${it.name} ${it.words}" }, { it.name }) { !isIdea(it.id) }

    fun search(text: String) = _state.update { now ->
        val best = now.closest(text)
        // A letter or two that fits nothing is the start of a word, and no app that nobody has made.
        if (best == null && text.trim().length < WORDS_TO_MAKE) return@update now
        val step = if (best == null) FirstStep.GAP else if (isIdea(best.id)) FirstStep.IDEA else FirstStep.FITS
        now.copy(step = step, words = text, near = best)
    }

    /** Goes on to making with these words, whatever is close to them. */
    fun describe(text: String) = _state.update { now -> now.copy(step = FirstStep.GAP, words = text, near = now.closest(text)) }

    /** Goes on with the person's own words. */
    fun own() = _state.update { it.copy(step = FirstStep.GAP) }

    fun added() = _state.update { it.copy(step = FirstStep.LOOK, added = true) }

    fun finish() {
        if (!seen.getBoolean(DONE, false)) seen.edit { putBoolean(DONE, true) }
    }

    companion object {
        const val PREFERENCES = "first-launch"
        const val DONE = "done"
    }
}

/** Where Android's Back leads. Null leaves it to Android, which closes the app. */
internal fun FirstState.back(): FirstStep? = when {
    step == FirstStep.ARRIVE -> null
    step != FirstStep.LOOK -> FirstStep.LOOK
    // Someone who has an app is past the beginning.
    added -> null
    else -> FirstStep.ARRIVE
}

/** @param making true once "Make it" was tapped. The screen stays as it is until the making chat has covered it. */
@Composable
fun FirstLaunch(model: FirstViewModel, making: Boolean, onTry: (String) -> Unit, onMake: (String?) -> Unit, onLeave: () -> Unit) {
    val words by model.state.collectAsStateWithLifecycle()
    val state = if (making) words.copy(making = true) else words
    val problem by model.problem.collectAsStateWithLifecycle()
    BackHandler(state.back() != null, model::back)
    Column {
        FirstBar(
            // "Make it" is the last part, whether it was reached by a tap on an idea or by the person's own words.
            when (state.step) { FirstStep.ARRIVE -> 1; FirstStep.GAP, FirstStep.IDEA -> 3; else -> 2 }, 3, onLeave,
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
                    look = model::look, open = { if (model.isIdea(it)) model.come(it) else onTry(it) }, search = model::search,
                    idea = { model.search(MISSING[it]) }, own = model::own, describe = model::describe,
                    make = { onMake(if (state.step == FirstStep.IDEA) state.near?.words else state.words) }, home = onLeave,
                ),
                model.gallery,
            ) { id, _ ->
                state.pieces.find { it.id == id }?.let { PlaygroundArt(id, it.name, it.words, named = true, model.pictures) }
            }
        }
    }
}
