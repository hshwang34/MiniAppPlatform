package dev.miniapp.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.QuietButton
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/** An app the person started and has not finished. */
data class Unfinished(val id: String, val name: String, val line: String)

/** Where making starts: say it, begin from something, or pick up where you left off. */
@Composable
fun MakeStartScreen(
    chat: ChatState, actions: ChatActions, theme: String?, unfinished: List<Unfinished>, starters: List<StoreApp>,
    onResume: (String) -> Unit, onRemix: (String) -> Unit, onCombine: () -> Unit, onMore: () -> Unit,
    pair: @Composable () -> Unit, art: @Composable (String) -> Unit,
) = Frame("Make", bar = true) {
    Heading(theme ?: "What do you want to make?", Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp))
    Composer(chat, actions, "An app that…")
    Scrolling {
        if (unfinished.isNotEmpty()) {
            Heading("Not finished yet", Modifier.padding(bottom = Space.M.dp))
            for (item in unfinished) Row(
                Modifier.fillMaxWidth().tappable("Continue") { onResume(item.id) }.padding(bottom = Space.L.dp),
                Arrangement.spacedBy(Space.L.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.padding(start = Space.S.dp).size(96.dp, 72.dp).draftFrame()) { art(item.id) }
                Column(Modifier.weight(1f).padding(start = Space.S.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall)
                    Support(item.line)
                }
            }
        }
        Surface(Modifier.fillMaxWidth().tappable("Combine two apps", onCombine), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column {
                Box(Modifier.fillMaxWidth().height(120.dp)) { pair() }
                Column(Modifier.padding(Space.L.dp)) {
                    Heading("Combine two apps")
                    Support("Put sounds into a year, or your plants on a wheel.")
                }
            }
        }
        Section("Or change one that works")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.M.dp)) {
            for (app in starters) PictureCard(app.name, "Remix", { onRemix(app.id) }, Modifier.width(150.dp), 112.dp) { art(app.id) }
        }
        QuietButton("See more in Discover", onMore, Modifier.padding(top = Space.S.dp))
    }
}

/** The part of the drawing the person touched. [x] and [y] run from 0 to 1. */
data class Pointed(val part: String, val x: Float, val y: Float, val ideas: List<String>, val kept: Boolean)

/**
 * @param answers names of pictures to choose from, or empty.
 * @param check what is being done now, or null while the person is still changing things.
 */
data class WorkState(
    val name: String, val chat: ChatState, val thinking: Boolean, val answers: List<String>, val ideas: List<String>,
    val versions: Int, val at: Int, val pointed: Pointed?, val kept: List<String>, val canFinish: Boolean,
    val check: String? = null, val checksDone: Int = 0, val checks: Int = 0, val ready: Boolean = false,
)

class WorkActions(
    val chat: ChatActions, val back: () -> Unit, val answer: (Int) -> Unit, val say: (String) -> Unit, val show: (Int) -> Unit,
    /** Changes the part that was pointed at. */
    val change: (String) -> Unit, val keep: () -> Unit, val leavePart: () -> Unit,
    val finish: () -> Unit, val place: () -> Unit, val share: () -> Unit,
)

/** The app is drawn at the top and changes with every answer. The talk is under it. */
@Composable
fun WorkspaceScreen(
    state: WorkState, actions: WorkActions, canvasMotion: Modifier, canvas: @Composable () -> Unit,
    version: @Composable (Int) -> Unit, answer: @Composable (Int) -> Unit,
) {
    val density = LocalDensity.current
    val typing = WindowInsets.ime.getBottom(density) > 0
    val height by animateDpAsState(if (state.ready) 300.dp else if (typing) 130.dp else 232.dp, tween(MotionMillis.MOVE), label = "canvas")
    Frame(
        state.name, actions.back,
        actions = { if (state.canFinish && !state.ready && state.check == null) Box(Modifier.padding(end = Space.S.dp)) { SmallButton("Finish", actions.finish) } },
        bottom = if (state.ready) ({
            MainButton("Put it on your homepage", actions.place)
            QuietButton("Share it", actions.share, Modifier.padding(top = Space.S.dp))
        }) else null,
    ) {
        val finished by animateFloatAsState(if (state.ready) 1f else 0f, tween(MotionMillis.INK_IN), label = "finished")
        Box(Modifier.padding(horizontal = Space.XL.dp, vertical = Space.M.dp).fillMaxWidth().height(height)) {
            Box(
                Modifier.fillMaxSize().then(canvasMotion).draftFrame(1f - finished)
                    .clip(RoundedCornerShape((20 * finished).dp)),
            ) { canvas() }
            state.pointed?.let { Pin(it) }
        }
        if (state.versions > 1 && !typing && !state.ready && state.check == null) Versions(state.versions, state.at, actions.show, version)
        when {
            state.ready -> Column(Modifier.padding(horizontal = Space.L.dp, vertical = Space.M.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                Heading("${state.name} is ready", style = MaterialTheme.typography.headlineLarge)
                Text("What you save in it stays on this phone. You can change the app any time.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.check != null -> Checking(state)
            else -> {
                Talk(state, actions, answer)
                AnimatedContent(state.pointed, transitionSpec = { (fadeIn(tween(MotionMillis.MOVE)) + slideInVertically(tween(MotionMillis.MOVE)) { it / 3 }) togetherWith fadeOut(tween(MotionMillis.TAP)) }, label = "part") { part ->
                    if (part == null) Composer(state.chat, actions.chat, if (state.canFinish) "Say what to change, or tap a part" else "Answer in your own words")
                    else PartPanel(part, actions)
                }
            }
        }
    }
}

/** Shows where the person pointed, with the name of that part. */
@Composable
private fun Pin(pointed: Pointed) {
    val colors = LocalPlatformColors.current
    val grow = remember(pointed.x, pointed.y) { Animatable(0f) }
    LaunchedEffect(grow) { grow.animateTo(1f, tween(MotionMillis.MOVE)) }
    Canvas(Modifier.fillMaxSize()) {
        val at = Offset(size.width * pointed.x, size.height * pointed.y)
        drawCircle(colors.draftFill, 26.dp.toPx() * grow.value, at, alpha = 0.35f)
        drawCircle(colors.draftLine, 26.dp.toPx() * grow.value, at, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
    }
}

@Composable
private fun PartPanel(part: Pointed, actions: WorkActions) = Surface(
    Modifier.padding(horizontal = Space.L.dp, vertical = Space.S.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(Modifier.padding(start = Space.L.dp, top = Space.S.dp, end = Space.S.dp, bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading(part.part, Modifier.weight(1f), MaterialTheme.typography.titleSmall)
            IconAction(R.drawable.ic_close, "Done", onClick = actions.leavePart)
        }
        if (part.kept) Support("Stays like this when other things change")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp), verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
            if (!part.kept) for (idea in part.ideas) SmallButton(idea, { actions.change(idea) }, "$idea. ${part.part}")
            SmallButton(if (part.kept) "Let it change again" else "Keep it like this", actions.keep)
        }
    }
}

/** Every version, side by side. Dragging across them plays the changes forward and back. */
@Composable
private fun Versions(count: Int, at: Int, onShow: (Int) -> Unit, version: @Composable (Int) -> Unit) {
    val colors = LocalPlatformColors.current
    val scroll = rememberScrollState()
    val show by rememberUpdatedState(onShow)
    LaunchedEffect(count) { scroll.animateScrollTo(scroll.maxValue) }
    Row(
        Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp).fillMaxWidth().horizontalScroll(scroll, enabled = false)
            .pointerInput(count) {
                val step = 60.dp.toPx()
                detectHorizontalDragGestures { change, _ -> change.consume(); show((change.position.x / step).toInt().coerceIn(0, count - 1)) }
            },
        Arrangement.spacedBy(Space.S.dp),
    ) {
        repeat(count) { i ->
            Box(
                Modifier.size(52.dp, 48.dp).clip(RoundedCornerShape(10.dp)).selectable(i == at, role = Role.Tab) { onShow(i) }
                    .border(if (i == at) 2.5.dp else 1.dp, if (i == at) colors.ink else colors.line, RoundedCornerShape(10.dp))
                    .semantics { contentDescription = "Version ${i + 1}" },
            ) { version(i) }
        }
    }
}

@Composable
private fun ColumnScope.Talk(state: WorkState, actions: WorkActions, answer: @Composable (Int) -> Unit) {
    val scroll = rememberScrollState()
    // Lines that were already read appear at once when the person comes back.
    var read by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.chat.lines.size, state.thinking, state.answers) {
        kotlinx.coroutines.delay(60)
        scroll.animateScrollTo(scroll.maxValue, tween(MotionMillis.INK_IN))
        read = state.chat.lines.size
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(Space.L.dp), Arrangement.spacedBy(Space.M.dp)) {
        state.chat.lines.forEachIndexed { i, line -> androidx.compose.runtime.key(i) { if (line.mine) Mine(line.text, i >= read) else Theirs(line.text, i >= read) } }
        AnimatedVisibility(state.thinking) { Drawing() }
        if (!state.thinking && state.answers.isNotEmpty()) Rise(true) { PictureChoices(state.answers, -1, actions.answer, answer) }
        if (!state.thinking && state.ideas.isNotEmpty()) Rise(true) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp)) { for (idea in state.ideas) SmallButton(idea, { actions.say(idea) }) }
        }
        if (state.kept.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Support("Kept as they are: ${state.kept.joinToString(", ").lowercase()}", Modifier.padding(start = Space.S.dp))
        }
    }
}

@Composable
private fun Rise(fresh: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shown = remember { MutableTransitionState(!fresh) }
    shown.targetState = true
    AnimatedVisibility(shown, modifier, enter = fadeIn(tween(MotionMillis.MOVE)) + slideInVertically(tween(MotionMillis.MOVE)) { it / 2 }) { content() }
}

@Composable
private fun ColumnScope.Mine(text: String, fresh: Boolean) = Rise(fresh, Modifier.align(Alignment.End).padding(start = Space.XXL.dp)) {
    Surface(shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(text, Modifier.padding(horizontal = Space.L.dp, vertical = Space.M.dp))
    }
}

/** The words arrive one after another. Their space is there from the start, so nothing jumps. */
@Composable
private fun Theirs(text: String, fresh: Boolean) {
    val words = remember(text) { text.split(' ') }
    val said = remember(text) { Animatable(if (fresh) 0f else words.size.toFloat()) }
    LaunchedEffect(said) { said.animateTo(words.size.toFloat(), tween(words.size * 45, easing = LinearEasing)) }
    Text(
        buildAnnotatedString {
            words.forEachIndexed { i, word ->
                if (i > 0) append(' ')
                if (i < said.value) append(word) else withStyle(SpanStyle(Color.Transparent)) { append(word) }
            }
        },
        Modifier.padding(end = Space.XL.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** A line being drawn, while the next answer is on its way. */
@Composable
private fun Drawing() {
    val color = LocalPlatformColors.current.draftLine
    val time by rememberInfiniteTransition(label = "drawing").animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "line")
    Canvas(Modifier.size(64.dp, 20.dp).semantics { contentDescription = "Drawing" }) {
        val from = ((time - 0.35f) * 1.35f).coerceIn(0f, 1f)
        val to = (time * 1.35f).coerceIn(0f, 1f)
        var last: Offset? = null
        for (i in 0..24) {
            val part = from + (to - from) * i / 24
            val next = Offset(size.width * part, size.height / 2 + kotlin.math.sin(part * 14f) * size.height * 0.3f)
            last?.let { drawLine(color, it, next, 2.dp.toPx(), StrokeCap.Round) }
            last = next
        }
    }
}

/** What is being checked now, and how many are done. */
@Composable
private fun ColumnScope.Checking(state: WorkState) {
    val colors = LocalPlatformColors.current
    Column(Modifier.weight(1f).padding(Space.L.dp), Arrangement.spacedBy(Space.L.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.XS.dp)) {
            repeat(state.checks) { i ->
                val done by animateFloatAsState(if (i < state.checksDone) 1f else 0f, tween(MotionMillis.INK_IN), label = "check")
                Canvas(Modifier.weight(1f).height(6.dp)) {
                    drawRect(colors.line)
                    if (i == state.checksDone) drawRect(colors.draftFill)
                    drawRect(colors.ink, size = size.copy(width = size.width * done))
                }
            }
        }
        AnimatedContent(state.check.orEmpty(), transitionSpec = { (fadeIn(tween(MotionMillis.MOVE)) + slideInVertically { it / 2 }) togetherWith fadeOut(tween(MotionMillis.TAP)) using SizeTransform(clip = false) }, label = "check") {
            Heading(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.typography.headlineSmall)
        }
        Support("You can leave. It keeps going, and you'll find it on your homepage.")
    }
}
