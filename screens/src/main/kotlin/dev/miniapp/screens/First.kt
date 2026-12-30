package dev.miniapp.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Panel
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/** What happens in front of the gallery when someone opens the app for the first time. The steps between them have their own screens. */
enum class FirstStep {
    /** Apps drift by, and their sentences are written. */ ARRIVE,
    /** The person tries apps, or says what is missing. */ LOOK,
    /** An app that may be what they said comes forward. */ FITS,
    /** Something that nobody has made yet comes forward. */ IDEA,
    /** Nothing fits. The gallery opens a space with their words in it. */ GAP,
    /** Their own app joins the gallery. */ JOIN,
}

/**
 * @param added true once an app was put on the homepage.
 * @param words what the person said is missing.
 * @param near the app that comes forward in [FirstStep.FITS].
 * @param mine the person's own app in [FirstStep.JOIN]. It is checked while [checking] is true.
 * @param making true from the tap on "Make it" until the making chat has taken over the screen.
 */
data class FirstState(
    val step: FirstStep,
    val pieces: List<Piece>,
    val ideas: List<String>,
    val added: Boolean = false,
    val words: String = "",
    val near: Piece? = null,
    val mine: String? = null,
    val checking: Boolean = false,
    val making: Boolean = false,
)

class FirstActions(
    val look: () -> Unit,
    val open: (String) -> Unit,
    val search: (String) -> Unit,
    val idea: (Int) -> Unit,
    /** Goes on with the person's own words, although something close exists. */
    val own: () -> Unit,
    val make: () -> Unit,
    val home: () -> Unit,
    /** Goes on to making an app from these words. */
    val describe: (String) -> Unit = {},
)

/** From this many letters on, what was typed can be what an app is made from. */
const val WORDS_TO_MAKE = 2

/** How far the person has come, and the way out. It stays above every step. */
@Composable
fun FirstBar(part: Int, parts: Int, onSkip: () -> Unit, out: String = "Skip") {
    val colors = LocalPlatformColors.current
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(
                start = Space.L.dp,
                end = Space.XS.dp,
            ),
        Arrangement.spacedBy(Space.S.dp),
        Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "Part $part of $parts" },
            Arrangement.spacedBy(Space.XS.dp),
        ) {
            repeat(parts) { i ->
                val done by animateFloatAsState(if (i < part) 1f else 0f, Motion.move(), label = "part")
                Canvas(Modifier.weight(1f).height(4.dp)) {
                    drawRect(colors.line)
                    drawRect(colors.ink, size = size.copy(width = size.width * done))
                }
            }
        }
        // Without a frame, so it stays quiet next to what the step is about.
        TextButton(onSkip, Modifier.heightIn(min = Size.TOUCH.dp)) {
            Text(out, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FirstScreen(
    state: FirstState,
    actions: FirstActions,
    gallery: GalleryState,
    art: @Composable (String, Boolean) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    var covered by remember { mutableIntStateOf(0) }
    // Kept above the steps, so what the person typed is still in the field when they come back to it.
    var typed by rememberSaveable { mutableStateOf("") }
    // With the keyboard up, the words may take all the room there is, so the field never ends up under it.
    val most = if (WindowInsets.isImeVisible) maxHeight else maxHeight * 0.76f
    // On a phone on its side the words stand beside the gallery. Below it, they would leave no room for it.
    val beside = maxHeight < 480.dp && maxWidth > maxHeight
    val panel = if (beside) minOf(420.dp, maxWidth / 2) else maxWidth
    val focus = when (state.step) {
        FirstStep.FITS, FirstStep.IDEA -> state.near?.id;
        FirstStep.JOIN -> state.mine.takeIf { state.checking };
        else -> null
    }
    Gallery(
        state.pieces, gallery, focus,
        state.words.takeIf {
            state.step == FirstStep.GAP
        },
        if (state.checking) setOfNotNull(state.mine) else emptySet(), if (beside) 0 else covered,
        actions.open, if (beside) Modifier.padding(end = panel) else Modifier, art,
    )
    Surface(
        if (beside) Modifier.align(Alignment.CenterEnd).width(panel).fillMaxHeight()
        else Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = most).onSizeChanged {
            covered = it.height
        },
        shape = if (beside) RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp) else RoundedCornerShape(
            topStart = 28.dp,
            topEnd = 28.dp,
        ),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        AnimatedContent(
            state.step,
            Modifier.windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ),
            // The words change places while the panel travels to its new height, so nothing jumps.
            transitionSpec = {
                fadeIn(Motion.move(MotionMillis.TAP / 2)) togetherWith fadeOut(Motion.tap()) using SizeTransform(
                    clip = false,
                ) { _, _ -> Motion.settle() }
            },
            label = "step",
        ) { step ->
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.L.dp).padding(
                    top = Space.XL.dp,
                    bottom = Space.L.dp,
                ),
                Arrangement.spacedBy(Space.S.dp),
            ) {
                when (step) {
                    FirstStep.ARRIVE -> {
                        Say("Every app starts as a sentence")
                        Sentences(gallery)
                        MainButton("Look around", actions.look)
                    }
                    FirstStep.LOOK -> Look(state, actions, typed) { typed = it }
                    FirstStep.FITS -> state.near?.let { near ->
                        Say("${near.name} might fit")
                        if (near.words.isNotEmpty()) Soft(
                            if (near.maker == null) "“${near.words}”" else "By ${near.maker}. “${near.words}”",
                        )
                        Choices("Try it", { actions.open(near.id) }, "Make my own", actions.own)
                    }
                    FirstStep.IDEA -> state.near?.let { near ->
                        Say(near.name)
                        // Blue alone never says that something is a draft.
                        Soft("An idea: “${near.words}”")
                        Choices("Make it", actions.make, "Keep looking", actions.look, !state.making)
                    }
                    FirstStep.GAP -> {
                        // Nobody has looked whether someone made this, so nothing is said about it. Nor about what
                        // comes next: that depends on whether a computer is connected.
                        Say("Let's make yours")
                        Choices("Make it", actions.make, "Keep looking", actions.look, !state.making)
                    }
                    FirstStep.JOIN -> {
                        Say(if (state.checking) "We're checking it now" else "It's in the Playground")
                        Soft(
                            if (state.checking) "We check that it's safe and honest before others find it."
                            else "Others can use it and make their own. You stay named as its maker.",
                        )
                        MainButton("Go to my homepage", actions.home, Modifier.padding(top = Space.S.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Say(text: String) =
    Heading(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.typography.headlineLarge)
@Composable
private fun Soft(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
@Composable
private fun Choices(main: String, onMain: () -> Unit, quiet: String, onQuiet: () -> Unit, enabled: Boolean = true) {
    MainButton(main, onMain, Modifier.padding(top = Space.S.dp), enabled)
    QuietButton(quiet, onQuiet, enabled = enabled)
}

@Composable
private fun ColumnScope.Look(state: FirstState, actions: FirstActions, text: String, onType: (String) -> Unit) {
    // Ideas come once the person starts to say something, so the gallery has more room before that.
    var asked by rememberSaveable { mutableStateOf(text.isNotEmpty()) }
    Say(if (state.added) "Is something missing?" else "Tap one you like")
    Soft(if (state.added) "Say what you'd like help with." else "Or say what you need.")
    val typed = text.trim()
    val go = {
        when (val sent = sent(typed, state.pieces)) {
            is Sent.Open -> actions.open(sent.id)
            is Sent.Make -> actions.describe(sent.words)
            null -> Unit
        }
    }
    SearchBox(
        text,
        onType,
        Modifier.onFocusChanged { if (it.hasFocus) asked = true },
        "What should it do?",
        MaterialTheme.colorScheme.background,
        onGo = go,
    )
    AnimatedVisibility(
        asked || state.added,
        enter = expandVertically(Motion.settle()) + fadeIn(Motion.move()),
        exit = shrinkVertically(Motion.settle()) + fadeOut(Motion.tap()),
    ) {
        val found = matching(text, state.pieces)
        // One row that scrolls sideways, whatever is in it. So typing changes what is offered and never how high the panel
        // is. The ideas stay while nothing on the wall answers. Making an app from the words is the arrow in the field.
        AnimatedContent(
            found.isEmpty(),
            Modifier.padding(top = Space.S.dp),
            transitionSpec = { fadeIn(Motion.move()) togetherWith fadeOut(Motion.tap()) },
            label = "found",
        ) { blank ->
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
                if (blank) state.ideas.forEachIndexed { i, idea -> SmallButton(idea, { actions.idea(i) }) }
                // What is on the wall answers while the person types.
                else for (piece in found) key(piece.id) {
                    Arriving { SmallButton(piece.name, { actions.open(piece.id) }) }
                }
            }
        }
    }
}

/** Where the arrow in the field and the keyboard's own key lead. */
internal sealed interface Sent {
    /** The words are the name of something on the wall. */
    data class Open(val id: String) : Sent
    /** Anything else is the person's own sentence, and an app is made from it. */
    data class Make(val words: String) : Sent
}

/** Null while there is too little to make anything from. What only resembles an app is offered beside the field, never opened in place of the words. */
internal fun sent(text: String, pieces: List<Piece>): Sent? {
    val typed = text.trim()
    pieces.firstOrNull { !it.mine && it.name.equals(typed, ignoreCase = true) }?.let { return Sent.Open(it.id) }
    return if (typed.length >= WORDS_TO_MAKE) Sent.Make(typed) else null
}

/** Fades in once, where it stands. */
@Composable
private fun Arriving(content: @Composable () -> Unit) {
    val there = remember { Animatable(0f) }
    LaunchedEffect(there) { there.animateTo(1f, Motion.move()) }
    Box(Modifier.graphicsLayer { alpha = there.value }) { content() }
}

private val WORD = Regex("[^\\p{L}\\p{N}]+")

/**
 * The few apps that answer what the person typed. A word that starts a word of the name counts double, and there one
 * letter is enough. In the sentence, only a word of three letters or more is looked for. The best come first.
 */
internal fun matching(text: String, pieces: List<Piece>, most: Int = 3): List<Piece> {
    val said = text.lowercase().split(WORD).filter { it.isNotEmpty() }
    if (said.isEmpty()) return emptyList()
    return pieces.filter { !it.mine }.map { piece ->
        val name = piece.name.lowercase().split(WORD)
        val about = piece.words.lowercase().split(WORD)
        piece to said.sumOf { word ->
            if (name.any { it.startsWith(word) }) 2 else if (word.length >= 3 && about.any { it.startsWith(word) }) 1
            else 0
        }
    }.filter { it.second > 0 }.sortedByDescending { it.second }.take(most).map { it.first }
}

/**
 * An app to try: someone else's, or the person's own first one.
 *
 * @param by who made it and the sentence it came from.
 * @param say what to do with it now.
 * @param line what is true in it now, or null if nothing is kept yet.
 * @param counted whether the person's use is counted, or null where that doesn't matter.
 */
data class Meeting(
    val name: String,
    val by: String?,
    val say: String,
    val line: String?,
    val main: String,
    val quiet: String,
    val counted: Boolean? = null,
)

@Composable
fun MeetScreen(
    state: Meeting,
    onMain: () -> Unit,
    onQuiet: () -> Unit,
    onCount: (Boolean) -> Unit,
    pictureMotion: Modifier,
    picture: @Composable () -> Unit,
) = Steps(
    bottom = {
        MainButton(state.main, onMain)
        QuietButton(state.quiet, onQuiet, Modifier.padding(top = Space.S.dp))
    },
) {
    Picture(pictureMotion.height(290.dp), picture)
    Column {
        Heading(state.name, style = MaterialTheme.typography.headlineLarge)
        state.by?.let { Soft(it) }
        state.line?.let { Soft(it) }
    }
    Text(state.say, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (state.counted != null) {
        val about = "Makers see how many people use their app in a week, never who."
        val choice = @Composable {
            SmallButton(if (state.counted) "Leave me out" else "Count me in", { onCount(!state.counted) })
        }
        if (LocalDensity.current.fontScale >= LARGE_TEXT)
            Column(verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
                Support(about)
                choice()
            }
        else Row(verticalAlignment = Alignment.CenterVertically) {
            Support(about, Modifier.weight(1f))
            choice()
        }
    }
}

/** How a first question to the assistant goes. It looks into an app only after a yes. */
enum class Asking { READY, MAY_I, LOOKING, ANSWERED, REFUSED }

data class AskState(val app: String, val line: String, val question: String, val answer: String, val asking: Asking)

@Composable
fun AskScreen(
    state: AskState,
    onAsk: () -> Unit,
    onAllow: (Boolean) -> Unit,
    onNext: () -> Unit,
    pictureMotion: Modifier,
    picture: @Composable () -> Unit,
) = Steps({ MainButton("Go on", onNext) }) {
    Heading("You can also just ask", style = MaterialTheme.typography.headlineLarge)
    Soft("${state.app} is on your homepage. Hold the power button and ask about any of your apps.")
    Picture(pictureMotion.height(170.dp), picture)
    Panel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        if (state.asking == Asking.READY) {
            Support("Try this one.", Modifier.padding(bottom = Space.S.dp))
            SmallButton("“${state.question}”", onAsk)
            return@Panel
        }
        Text(state.question, style = MaterialTheme.typography.titleSmall)
        AnimatedContent(
            state.asking,
            Modifier.padding(top = Space.S.dp),
            transitionSpec = { fadeIn(Motion.move()) togetherWith fadeOut(Motion.tap()) },
            label = "asking",
        ) { asking ->
            Column {
                when (asking) {
                    Asking.MAY_I -> {
                        Text("May I look in ${state.app}? You decide this for each app.")
                        FlowRow(
                            Modifier.padding(top = Space.S.dp),
                            Arrangement.spacedBy(Space.S.dp),
                            Arrangement.spacedBy(Space.S.dp),
                        ) {
                            SmallButton("You may look", { onAllow(true) })
                            SmallButton("Not now", { onAllow(false) })
                        }
                    }
                    Asking.LOOKING -> Drawing()
                    Asking.REFUSED -> Text("Then I won't. You can change that in the app, with the sliders at the top.")
                    else -> {
                        Text(state.answer)
                        Support(
                            "I can only look. Changing things is a separate yes.",
                            Modifier.padding(top = Space.S.dp),
                        )
                    }
                }
            }
        }
    }
}

/** A step with something to do, and the way on at the bottom. */
@Composable
private fun Steps(bottom: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(
        WindowInsets.safeDrawing,
    ),
) {
    Box(Modifier.weight(1f)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(
                horizontal = Space.L.dp,
                vertical = Space.S.dp,
            ),
            Arrangement.spacedBy(Space.M.dp),
            content = content,
        )
    }
    Column(Modifier.padding(horizontal = Space.L.dp, vertical = Space.S.dp), content = bottom)
}
