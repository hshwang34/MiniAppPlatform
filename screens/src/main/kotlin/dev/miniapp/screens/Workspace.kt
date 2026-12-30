package dev.miniapp.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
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
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.lastShown
import dev.miniapp.design.pressed
import dev.miniapp.design.reducedMotion
import kotlinx.coroutines.delay

/** An app the person started and has not finished. */
data class Unfinished(val id: String, val name: String, val line: String)

/** Where making starts: say it, begin from something, or pick up where you left off. */
@Composable
fun MakeStartScreen(
    chat: ChatState,
    actions: ChatActions,
    theme: String?,
    unfinished: List<Unfinished>,
    starters: List<StoreApp>,
    onResume: (String) -> Unit,
    onRemix: (String) -> Unit,
    onCombine: () -> Unit,
    onMore: () -> Unit,
    pair: @Composable () -> Unit,
    art: @Composable (String) -> Unit,
) = Frame("", bar = true) {
    Heading(
        theme ?: "What do you want to make?",
        Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.L.dp),
        MaterialTheme.typography.headlineLarge,
    )
    Composer(chat, actions, "An app that…", tall = true)
    Scrolling {
        if (unfinished.isNotEmpty()) {
            Heading(
                "Drafts",
                Modifier.padding(top = Space.S.dp, bottom = Space.XS.dp),
                MaterialTheme.typography.titleSmall,
            )
            for (item in unfinished) StartedRow(item.name, item.line, { onResume(item.id) }) { art(item.id) }
        }
        Surface(
            Modifier.fillMaxWidth().tappable("Combine two apps", onCombine),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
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
            for (app in starters) PictureCard(app.name, "Remix", {
                onRemix(app.id)
            }, Modifier.width(150.dp), 112.dp) { art(app.id) }
        }
        QuietButton("See more in the Playground", onMore, Modifier.padding(top = Space.S.dp))
    }
}

/**
 * An app that was started, with a picture of it. Every row keeps the place of a picture, so that the names stand in
 * one line whether or not there is one.
 *
 * @param draft false for an app that is finished, which never has the frame of a draft.
 * @param onRemove asks to remove it, after a long press or from a screen reader's actions. Null when it can't be removed.
 * @param art null when there is nothing to show yet.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StartedRow(
    name: String,
    line: String,
    onResume: () -> Unit,
    draft: Boolean = true,
    onRemove: (() -> Unit)? = null,
    art: (@Composable () -> Unit)?,
) {
    val touch = remember { MutableInteractionSource() }
    val colors = LocalPlatformColors.current
    Row(
        Modifier.fillMaxWidth().pressed(touch)
            .combinedClickable(
                touch,
                null,
                onClickLabel = "Continue",
                role = Role.Button,
                onLongClickLabel = if (onRemove != null) "Remove" else null,
                onLongClick = onRemove,
                onClick = onResume,
            )
            .semantics {
                if (onRemove != null) customActions = listOf(
                    CustomAccessibilityAction("Remove") {
                        onRemove()
                        true
                    },
                )
            }
            .heightIn(min = Size.TOUCH.dp).padding(vertical = STARTED_GAP.dp),
        Arrangement.spacedBy(Space.L.dp),
        Alignment.CenterVertically,
    ) {
        val place = Modifier.padding(start = Space.S.dp).size(96.dp, 72.dp)
        if (art == null) Box(place.clip(SmallPicture).background(colors.sheetInset))
        // A finished picture is mostly white. In the dark, a thin line keeps its edge from glaring.
        else Box(
            place.then(
                if (draft) Modifier.draftFrame() else Modifier.clip(SmallPicture).then(
                    if (isSystemInDarkTheme()) Modifier.border(1.dp, colors.line, SmallPicture) else Modifier,
                ),
            ),
        ) { art() }
        Column(Modifier.weight(1f).padding(start = Space.S.dp)) {
            // One line, as in the top bar of its chat. The line below says the rest.
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Support(line)
        }
    }
}

/** Above and below each row. The lines of a draft's frame run past its corners, and 12 dp stay free between two frames. */
private const val STARTED_GAP = 6f + Size.DRAFT_OVERRUN

/** The part of the drawing the person touched. [x] and [y] run from 0 to 1. */
data class Pointed(val part: String, val x: Float, val y: Float, val ideas: List<String>, val kept: Boolean)

/**
 * @param answers names of pictures to choose from, or empty.
 * @param check what is being done now, or null while the person is still changing things.
 */
data class WorkState(
    val name: String,
    val chat: ChatState,
    val thinking: Boolean,
    val answers: List<String>,
    val ideas: List<String>,
    val versions: Int,
    val at: Int,
    val pointed: Pointed?,
    val kept: List<String>,
    val canFinish: Boolean,
    val does: List<String> = emptyList(),
    val check: String? = null,
    val checksDone: Int = 0,
    val checks: Int = 0,
    val ready: Boolean = false,
    /** Things to know about an app of one's own, for the first time someone waits for one. */
    val facts: List<String> = emptyList(),
)

class WorkActions(
    val chat: ChatActions,
    val back: () -> Unit,
    val answer: (Int) -> Unit,
    val say: (String) -> Unit,
    val show: (Int) -> Unit,
    /** Changes the part that was pointed at. */
    val change: (String) -> Unit,
    val keep: () -> Unit,
    val leavePart: () -> Unit,
    /** Takes back what was just said, while the answer is on its way. */
    val stop: () -> Unit,
    val finish: () -> Unit,
    val place: () -> Unit,
    /** Null in the first launch, where trying the app comes next. */
    val share: (() -> Unit)?,
)

/** The app is drawn at the top and changes with every answer. The talk is under it. */
@Composable
fun WorkspaceScreen(
    state: WorkState,
    actions: WorkActions,
    canvasMotion: Modifier,
    canvas: @Composable () -> Unit,
    version: @Composable (Int) -> Unit,
    answer: @Composable (Int) -> Unit,
) {
    val density = LocalDensity.current
    val typing = WindowInsets.ime.getBottom(density) > 0
    val height by animateDpAsState(
        if (state.ready) 300.dp else if (typing) 130.dp else 232.dp,
        tween(MotionMillis.MOVE),
        label = "canvas",
    )
    Frame(
        state.name,
        actions.back,
        actions = {
            if (state.canFinish && !state.ready && state.check == null) Box(Modifier.padding(end = Space.S.dp)) {
                SmallButton("Finish", actions.finish)
            }
        },
        bottom = if (state.ready) (
            {
                MainButton(if (actions.share != null) "Put it on your homepage" else "Try it", actions.place)
                actions.share?.let { QuietButton("Share it", it, Modifier.padding(top = Space.S.dp)) }
            }
            ) else null,
    ) {
        val finished by animateFloatAsState(if (state.ready) 1f else 0f, tween(MotionMillis.INK_IN), label = "finished")
        Box(Modifier.padding(horizontal = Space.XL.dp, vertical = Space.M.dp).fillMaxWidth().height(height)) {
            Box(
                Modifier.fillMaxSize().then(canvasMotion).draftFrame(1f - finished)
                    .clip(RoundedCornerShape((20 * finished).dp)),
            ) { canvas() }
            state.pointed?.let { Pin(it) }
        }
        if (state.versions > 1 && !typing && !state.ready && state.check == null) Versions(
            state.versions,
            state.at,
            actions.show,
            version = version,
        )
        when {
            state.ready -> Column(
                Modifier.padding(horizontal = Space.L.dp, vertical = Space.M.dp).semantics {
                    liveRegion = LiveRegionMode.Polite
                },
            ) {
                Heading("${state.name} is ready", style = MaterialTheme.typography.headlineLarge)
                for (fact in state.does) Does(fact, Modifier.padding(top = Space.S.dp))
                Text(
                    "What you save in it stays on this phone. You can change the app any time.",
                    Modifier.padding(top = Space.S.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.check != null -> Checking(state)
            else -> {
                var boxTop by remember { mutableFloatStateOf(0f) }
                Talk(state, actions, { boxTop }, version, answer)
                Composer(
                    state.chat,
                    actions.chat,
                    when {
                        state.pointed != null -> "Say what to change about it";
                        state.thinking -> "One moment";
                        state.canFinish -> "Say what to change, or tap a part";
                        else -> "Or say it in your own words"
                    },
                    Modifier.onGloballyPositioned { boxTop = it.positionInRoot().y },
                    stop = actions.stop.takeIf { state.thinking },
                    about = state.pointed?.let { part -> { About(part, actions) } },
                )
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
        drawCircle(
            colors.draftLine,
            26.dp.toPx() * grow.value,
            at,
            style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()),
        )
    }
}

/** The part that was pointed at sits in the message box, so the next words are about it. The usual changes are one tap away. */
@Composable
private fun About(part: Pointed, actions: WorkActions) = Column(Modifier.padding(start = Space.S.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).border(2.dp, LocalPlatformColors.current.draftLine, CircleShape))
        Text(part.part, Modifier.weight(1f).padding(start = Space.S.dp), style = MaterialTheme.typography.titleSmall)
        SmallButton(
            if (part.kept) "Let it change" else "Keep as it is",
            actions.keep,
            "${if (part.kept) "Let it change" else "Keep as it is"}. ${part.part}",
        )
        IconAction(R.drawable.ic_close, "Done", onClick = actions.leavePart)
    }
    if (part.kept) Support("It stays like this when other things change.", Modifier.padding(bottom = Space.S.dp))
    else Row(
        Modifier.fillMaxWidth().padding(top = Space.XS.dp).horizontalScroll(rememberScrollState()),
        Arrangement.spacedBy(Space.S.dp),
    ) {
        for (idea in part.ideas) SmallButton(idea, { actions.change(idea) }, "$idea. ${part.part}")
    }
}

/** Something the app does that its drawing can't show. */
@Composable
private fun Does(text: String, modifier: Modifier = Modifier) =
    Row(modifier, Arrangement.spacedBy(Space.S.dp), Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(LocalPlatformColors.current.ink, CircleShape))
        Text(text, style = MaterialTheme.typography.titleSmall)
    }

/**
 * Every version, side by side. Dragging across them plays the changes forward and back.
 *
 * @param name what one of them is called for a screen reader, before its number.
 */
@Composable
fun Versions(count: Int, at: Int, onShow: (Int) -> Unit, name: String = "Version", version: @Composable (Int) -> Unit) {
    val colors = LocalPlatformColors.current
    val scroll = rememberScrollState()
    val show by rememberUpdatedState(onShow)
    LaunchedEffect(count) { scroll.animateScrollTo(scroll.maxValue) }
    Row(
        Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp).fillMaxWidth().horizontalScroll(
            scroll,
            enabled = false,
        )
            .pointerInput(count) {
                val step = 60.dp.toPx()
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    show((change.position.x / step).toInt().coerceIn(0, count - 1))
                }
            },
        Arrangement.spacedBy(Space.S.dp),
    ) {
        val before = remember { count }
        // A light picture in the dark gets a thin line around it, so that its edge doesn't glare.
        val dark = isSystemInDarkTheme()
        repeat(count) { i ->
            val grown = remember { Animatable(if (i < before) 1f else 0.4f) }
            LaunchedEffect(grown) { grown.animateTo(1f, tween(MotionMillis.MOVE)) }
            Box(
                Modifier.graphicsLayer {
                    scaleX = grown.value
                    scaleY = grown.value
                    alpha = grown.value
                }.size(52.dp, 48.dp).clip(RoundedCornerShape(10.dp)).selectable(
                    i == at,
                    role = Role.Tab,
                ) { onShow(i) }
                    .semantics { contentDescription = "$name ${i + 1}" }
                    // The ring stands around the picture with a gap. On the picture itself it can't be seen if both are dark.
                    .then(
                        if (i == at) Modifier.border(3.dp, colors.ink, RoundedCornerShape(10.dp)).padding(6.dp).clip(
                            RoundedCornerShape(4.dp),
                        ) else if (dark) Modifier.border(1.dp, colors.line, RoundedCornerShape(10.dp)) else Modifier,
                    ),
            ) { version(i) }
        }
    }
}

/** What was asked last. It stays the same while its pictures leave the screen. */
private data class Question(val line: Int, val names: List<String>)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ColumnScope.Talk(
    state: WorkState,
    actions: WorkActions,
    boxTop: () -> Float,
    version: @Composable (Int) -> Unit,
    answer: @Composable (Int) -> Unit,
) {
    val lines = state.chat.lines
    val scroll = rememberScrollState()
    // Lines that were already read appear at once when the person comes back.
    var read by rememberSaveable { mutableIntStateOf(0) }
    // Pictures and ideas wait until the words before them are there.
    var said by remember { mutableIntStateOf(0) }
    LaunchedEffect(lines.size) {
        delay(60)
        read = lines.size
    }
    LaunchedEffect(scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue, tween(MotionMillis.MOVE)) }
    val settled = !state.thinking && said >= lines.size
    val asked = Question(lines.size, state.answers)
    val question = lastShown(asked.takeIf { state.answers.isNotEmpty() && !state.thinking }) ?: asked

    SharedTransitionLayout(Modifier.weight(1f).fillMaxWidth()) {
        // A picture that was picked moves from the question into the answer.
        val move: @Composable AnimatedVisibilityScope.(String) -> Modifier = { key ->
            Modifier.sharedBounds(
                rememberSharedContentState(key),
                this,
                boundsTransform = { _, _ -> tween(MotionMillis.MOVE + 80) },
            )
        }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(Space.L.dp), Arrangement.spacedBy(Space.M.dp)) {
            lines.forEachIndexed { i, line ->
                key(i) {
                    if (!line.mine) Theirs(line, i >= read) { said = maxOf(said, i + 1) }
                    else if (line.picked != null) Rise(i >= read, Modifier.align(Alignment.End)) {
                        Bubble(line) {
                            line.shows?.let { at ->
                                Box(
                                    move("$i ${line.picked}").size(112.dp, 84.dp).clip(SmallPicture).clickable(
                                        onClickLabel = "Show this version",
                                    ) { actions.show(at) },
                                ) { version(at) }
                            }
                        }
                    } else Flying(i >= read, boxTop, Modifier.align(Alignment.End)) { Bubble(line) }
                }
            }
            AnimatedVisibility(
                settled && state.answers.isNotEmpty(),
                enter = expandVertically(tween(MotionMillis.MOVE)) + fadeIn(tween(MotionMillis.TAP)),
                exit = fadeOut(tween(MotionMillis.TAP)) + shrinkVertically(tween(MotionMillis.MOVE)),
            ) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
                    question.names.forEachIndexed { i, name ->
                        // One after the other, from the left.
                        val here = remember(question) { Animatable(0f) }
                        LaunchedEffect(here) { here.animateTo(1f, tween(MotionMillis.MOVE, i * 70)) }
                        Column(
                            Modifier.graphicsLayer {
                                alpha = here.value
                                translationY = (1 - here.value) * 24.dp.toPx()
                            }.width(124.dp).tappable { if (settled) actions.answer(i) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                this@AnimatedVisibility.move("${question.line} $i").fillMaxWidth().height(93.dp).clip(
                                    SmallPicture,
                                ),
                            ) { answer(i) }
                            Text(
                                name,
                                Modifier.padding(vertical = Space.XS.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(state.thinking, enter = fadeIn(tween(MotionMillis.MOVE)), exit = fadeOut(tween(0))) {
                Drawing()
            }
            if (settled && state.ideas.isNotEmpty()) Rise(true) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
                    for (idea in state.ideas) SmallButton(idea, { actions.say(idea) })
                }
            }
            if (state.kept.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_lock),
                    null,
                    Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Support(
                    "Kept as they are: ${state.kept.joinToString(", ").lowercase()}",
                    Modifier.padding(start = Space.S.dp),
                )
            }
        }
    }
}

@Composable
private fun Rise(
    fresh: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable AnimatedVisibilityScope.() -> Unit,
) {
    val shown = remember { MutableTransitionState(!fresh).apply { targetState = true } }
    AnimatedVisibility(
        shown,
        modifier,
        enter = fadeIn(tween(MotionMillis.MOVE)) + slideInVertically(tween(MotionMillis.MOVE)) { it / 4 },
        content = content,
    )
}

/** Words leave the message box and travel to their place in the talk. */
@Composable
private fun Flying(fresh: Boolean, from: () -> Float, modifier: Modifier, content: @Composable () -> Unit) {
    val way = remember { Animatable(if (fresh) 1f else 0f) }
    var top by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(way) { way.animateTo(0f, tween(MotionMillis.MOVE + 80)) }
    Box(modifier.onGloballyPositioned { top = it.positionInRoot().y }) {
        Box(Modifier.graphicsLayer { translationY = way.value * (from() - top).coerceAtLeast(0f) }) { content() }
    }
}

@Composable
private fun Bubble(line: ChatLine, picture: (@Composable () -> Unit)? = null) = Mine {
    Column(Modifier.padding(if (picture != null || line.photo != null) Space.S.dp else 0.dp)) {
        picture?.invoke()
        line.photo?.let {
            Image(it, "Your photo", Modifier.size(168.dp, 126.dp).clip(SmallPicture), contentScale = ContentScale.Crop)
        }
        if (line.text.isNotEmpty()) Column(
            Modifier.padding(
                horizontal = if (picture != null) Space.S.dp else Space.L.dp,
                vertical = if (picture != null) Space.XS.dp else Space.M.dp,
            ),
        ) {
            line.about?.let { Support(it) }
            Text(line.text)
        }
    }
}

/** What the person said, on their own side. */
@Composable
fun Mine(content: @Composable () -> Unit) = Surface(
    Modifier.padding(start = Space.XXL.dp),
    shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    content = content,
)

@Composable
private fun Theirs(line: ChatLine, fresh: Boolean, onSaid: () -> Unit) {
    var said by remember(line.text) { mutableStateOf(!fresh) }
    Column(Modifier.padding(end = Space.XL.dp)) {
        ArrivingWords(line.text, fresh) {
            said = true
            onSaid()
        }
        line.does?.let { if (said) Rise(fresh) { Does(it, Modifier.padding(top = Space.S.dp)) } }
    }
}

/**
 * The words arrive one after another. Their space is there from the start, so nothing jumps.
 *
 * @param fresh false for words that were there before, which appear at once.
 */
@Composable
fun ArrivingWords(text: String, fresh: Boolean, modifier: Modifier = Modifier, onSaid: () -> Unit = {}) {
    val words = remember(text) { text.split(' ') }
    val said = remember(text) { Animatable(if (fresh) 0f else words.size.toFloat()) }
    val done by rememberUpdatedState(onSaid)
    LaunchedEffect(said) {
        said.animateTo(words.size.toFloat(), tween((words.size * 38).coerceAtMost(900), easing = LinearEasing))
        done()
    }
    val ink = MaterialTheme.colorScheme.onBackground
    Text(
        // Once all words are there, they are plain text again.
        if (said.value >= words.size) buildAnnotatedString { append(text) } else buildAnnotatedString {
            words.forEachIndexed { i, word ->
                if (i > 0) append(' ')
                // The newest words are still faint.
                withStyle(SpanStyle(ink.copy(alpha = ((said.value - i) / 3).coerceIn(0f, 1f)))) { append(word) }
            }
        },
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = ink,
        style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
    )
}

/** A line being drawn, while the next answer is on its way. With animations removed it is the whole line, and still. */
@Composable
fun Drawing(width: Dp = 64.dp) {
    val color = LocalPlatformColors.current.draftLine
    val time = if (reducedMotion()) null else rememberInfiniteTransition(label = "drawing")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "line")
    Canvas(Modifier.size(width, 20.dp).semantics { contentDescription = "Drawing" }) {
        val from = time?.let { ((it.value - 0.35f) * 1.35f).coerceIn(0f, 1f) } ?: 0f
        val to = time?.let { (it.value * 1.35f).coerceIn(0f, 1f) } ?: 1f
        var last: Offset? = null
        for (i in 0..24) {
            val part = from + (to - from) * i / 24
            val next =
                Offset(
                    size.width * part,
                    size.height / 2 + kotlin.math.sin(part * 14f * (width / 64.dp)) * size.height * 0.3f,
                )
            last?.let { drawLine(color, it, next, 2.dp.toPx(), StrokeCap.Round) }
            last = next
        }
    }
}

/** What is being checked now, and how many are done. */
@Composable
private fun ColumnScope.Checking(state: WorkState) {
    val colors = LocalPlatformColors.current
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Space.L.dp),
        Arrangement.spacedBy(Space.L.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.XS.dp)) {
            repeat(state.checks) { i ->
                val done by animateFloatAsState(
                    if (i < state.checksDone) 1f else 0f,
                    tween(MotionMillis.INK_IN),
                    label = "check",
                )
                Canvas(Modifier.weight(1f).height(6.dp)) {
                    drawRect(colors.line)
                    if (i == state.checksDone) drawRect(colors.draftFill)
                    drawRect(colors.ink, size = size.copy(width = size.width * done))
                }
            }
        }
        AnimatedContent(
            state.check.orEmpty(),
            transitionSpec = {
                (
                    fadeIn(tween(MotionMillis.MOVE)) + slideInVertically {
                        it / 2
                    }
                    ) togetherWith fadeOut(tween(MotionMillis.TAP)) using SizeTransform(clip = false)
            },
            label = "check",
        ) {
            Heading(
                it,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                MaterialTheme.typography.headlineLarge,
            )
        }
        Support("You can leave. It keeps going, and you'll find it on your homepage.")
        // One after the other, so there is something new to read for as long as it takes.
        state.facts.forEachIndexed { i, fact ->
            AnimatedVisibility(
                state.checksDone >= i,
                enter = fadeIn(tween(MotionMillis.INK_IN)) + slideInVertically(tween(MotionMillis.INK_IN)) { it / 2 },
            ) { Does(fact) }
        }
    }
}
