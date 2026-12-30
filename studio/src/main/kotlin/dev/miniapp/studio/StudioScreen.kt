package dev.miniapp.studio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.miniapp.design.Motion
import dev.miniapp.design.Size as Sizes
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.reducedMotion
import dev.miniapp.design.rememberHaptics
import dev.miniapp.screens.Frame
import dev.miniapp.screens.SmallButton
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The chat for one project.
 *
 * @param projectKey a new one from [ProjectStore.newKey], or that of a project.
 */
@Composable
internal fun StudioScreen(studio: Studio, projectKey: String, onBack: () -> Unit, onPair: () -> Unit) {
    val connection = studio.connection(projectKey)
    if (connection == null) {
        Frame(NEW_APP, onBack) {
            Text("This version can't connect to a computer, so it can't make apps.", Modifier.padding(Space.L.dp))
        }
        return
    }
    val (model, dictation) = chat(studio, connection, projectKey)
    StudioChat(model, dictation, onBack, onPair)
}

/** What a screen needs to write in a project's chat. Both the start screen and the chat itself begin with this. */
@Composable
internal fun chat(studio: Studio, connection: BuilderConnection, key: String): Pair<StudioModel, Dictation> {
    val model = viewModel(key = "studio-$key") { StudioModel(studio, connection, key) }
    val context = LocalContext.current.applicationContext
    val dictation = remember(studio) { studio.dictation(context) }
    if (!ProjectStore.isDemo(key)) studio.pairing?.let { FollowPairing(it, model.sync) }
    return model to dictation
}

/** Tells each about the other: a refused token means a new code, and a new code is worth another try. */
@Composable
internal fun FollowPairing(pairing: Pairing, sync: ProjectSync) {
    val link by sync.link.collectAsStateWithLifecycle()
    LaunchedEffect(link) { if (link == Link.NOT_PAIRED) pairing.check() }
    val usable = pairing.state.collectAsStateWithLifecycle().value?.isUsable == true
    LaunchedEffect(usable) { if (usable) sync.retryNow() }
}

/** The drawing is at the top and changes with every answer. The talk is under it. */
@Composable
internal fun StudioChat(model: StudioModel, dictation: Dictation, onBack: () -> Unit, onPair: () -> Unit) {
    // Blank for the moment that it takes to read the project.
    val project = model.project.collectAsStateWithLifecycle().value ?: return Frame("", onBack) { }
    val conversation = remember(project) { Conversation(project) }
    val install by model.install.collectAsStateWithLifecycle()
    Felt(project, install)
    // The app that was approved here a moment ago goes straight to the platform's question, if this chat is in front.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(project.lastEventId) {
        model.arrived(inFront = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    val look = rememberLook(conversation.drafts.size)
    val picked = look.at(conversation)
    // Something to decide is never hidden behind the drawing.
    val closer = look.isCloser && picked?.screen != null && conversation.open == null
    // A part belongs to the large drawing. It is gone in the same frame, and is not there again the next time.
    val shown = picked?.inView(closer)
    LaunchedEffect(closer) { if (!closer) look.part = null }
    BackHandler(closer) { look.isCloser = false }
    Frame(
        // The same name as in the list of chats: the app's once it has one, and the person's first words until then.
        // Before anything is sent, words that wait in the field are right below and are not said twice.
        if (conversation.items.isEmpty()) NEW_APP else project.title,
        onBack = { if (closer) look.isCloser = false else onBack() },
        actions = {
            if (conversation.canFinish && shown != null && !project.isUsedUp) SmallButton(
                "Finish",
                { model.finish(shown.draft.version) },
                "Finish. You check it before anything is built",
            )
        },
    ) { DrawingAndTalk(model, dictation, project, conversation, install, look, shown, closer, onPair) }
}

/**
 * The drawing, the talk and the message field, as the screen has room for them.
 *
 * @param shown the drawing in view, if there is one yet.
 * @param closer one screen of it is large.
 */
@Composable
private fun ColumnScope.DrawingAndTalk(
    model: StudioModel,
    dictation: Dictation,
    project: Project,
    conversation: Conversation,
    install: InstallState,
    look: Look,
    shown: Shown?,
    closer: Boolean,
    onPair: () -> Unit,
) {
    // Read every time and not only while typing. Inside the condition, Compose made everything below again when the
    // keyboard opened. That took the focus from the message field, and the keyboard closed.
    val density = LocalDensity.current
    val height = LocalConfiguration.current.screenHeightDp
    val typing = WindowInsets.ime.getBottom(density) > 0
    // Without room the keyboard would push the message field out, which closes the keyboard, and so on for ever.
    // Each answer still says that it comes from the demo.
    val onlyTalk = typing && (density.fontScale >= LARGE_TEXT || height < SHORT_SCREEN)
    // What it says now, or what it was when this project last heard from it.
    val scripted = model.sync.scripted.collectAsStateWithLifecycle().value ?: (model.isOnPhone || project.scripted)
    if (scripted && !onlyTalk) Support(
        DEMO_NOTE,
        Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp),
    )
    // On a phone on its side the drawing is beside the talk. Above it, it would leave no room for the message field.
    val beside = height < SHORT_SCREEN
    val room = roomForDrawing(conversation)
    // Upright, the one large screen lies over the drawings and the talk and fades in, once its picture is there.
    // What is under it stays drawn until it covers everything, so no frame in between is empty.
    val large = closer && !beside
    val cover = rememberCover(large)
    // Under the large screen there is nothing to see, to tap or to read aloud.
    val under = !large || !cover.isWhole
    val drawing: @Composable ColumnScope.() -> Unit = {
        if (shown != null) {
            if (closer && beside) Closer(shown, model, look)
            else if (!onlyTalk && under) {
                SmallDrawing(shown, conversation, model, look, typing, slim = !beside && room.isTight, room.enlarge)
            }
        }
    }
    // How high the message field is with what stands on it. The large screen ends where that begins.
    var field by remember { mutableIntStateOf(0) }
    // Beside the large screen, the line for a part has its room in the message box before a part is tapped.
    val partRoom = closer && !shown?.screen?.parts.isNullOrEmpty()
    // The box takes a moment to grow by that line, and to give it back. The large screen has its final height from
    // its first frame and keeps it on its way out, so the drawing in it never changes size while it fades.
    val line = with(density) { Sizes.TOUCH.dp.roundToPx() }
    val grows = large && partRoom && shown?.part == null && shown?.isNewest == true
    val held = remember(large) { Snapshot.withoutReadObservation { field } + if (grows) line else 0 }
    Box(Modifier.weight(1f)) {
        Column(Modifier.fillMaxSize()) {
            if (!beside) drawing()
            // The field is always at the same place in here, so nothing takes the focus from it.
            Row(Modifier.weight(1f)) {
                if (beside && shown != null && !onlyTalk) Column(
                    if (closer) Modifier.weight(1f) else Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    content = drawing,
                )
                Column(Modifier.weight(1f)) {
                    if (under) Thread(model, project, conversation, install, look, Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                    Column(Modifier.onSizeChanged { field = it.height }) {
                        if (conversation.working != null) Working(conversation, model::stop)
                        Composer(
                            model, dictation, conversation, project.draft.photos, scripted, onPair,
                            hint = hintFor(conversation, shown),
                            // On a phone on its side, a little more space would push the words out of the field.
                            modifier = Modifier.padding(
                                horizontal = Space.L.dp,
                                vertical = if (onlyTalk) Space.XS.dp else Space.S.dp,
                            ),
                            about = shown?.takeIf { it.part != null || !it.isNewest || partRoom }
                                ?.let { { AboutWords(it, look, large = closer) } },
                            // There would be nobody to answer.
                            canWrite = !project.isUsedUp,
                            // An empty chat is for writing, so the keyboard is there. A chat with words in it is for
                            // reading.
                            writesFirst = conversation.items.isEmpty(),
                        ) { model.send(shown?.about(closer)) }
                    }
                }
            }
        }
        if ((large || cover.isThere) && shown != null) {
            OverEverything(cover, below = { maxOf(field, held) }) {
                Closer(shown, model, look) { cover.pictured = true }
            }
        }
    }
}

/** What the message field says before anything is written in it. */
internal fun hintFor(conversation: Conversation, shown: Shown?) = when {
    conversation.items.isEmpty() -> START_HINT
    shown?.part != null -> "Say what to change about it"
    shown != null && !shown.isNewest -> "Say what to change in drawing ${shown.number}"
    conversation.open is BuilderEvent.Ask -> "Or say it in your own words"
    conversation.open is BuilderEvent.Similar -> "Or say what yours should do"
    conversation.open is BuilderEvent.Layouts -> "Or ask for something else"
    shown != null && conversation.canWrite -> "Say what to change"
    else -> "Reply or change something"
}

/** The drawing above or beside the talk. While it is [slim] it is one line, and a tap makes it larger again. */
@Composable
private fun SmallDrawing(
    shown: Shown,
    conversation: Conversation,
    model: StudioModel,
    look: Look,
    typing: Boolean,
    slim: Boolean,
    onEnlarge: () -> Unit,
) = Settling(
    // Its own ground, above the talk, so that nothing of the talk shows around the drawings.
    slim,
    Modifier.fillMaxWidth().zIndex(1f).background(MaterialTheme.colorScheme.background),
) {
    if (slim) DraftStrip(shown, model, onEnlarge)
    else Column { DraftAtTheTop(shown, conversation.drafts, model, look, typing) }
}

/**
 * @property isTight the drawing above the talk has to be small.
 * @property enlarge the person wants it large all the same.
 */
private class Room(val isTight: Boolean, val enlarge: () -> Unit)

/**
 * A card that waits for a decision, and the build, need the room more than the drawing does. It gives way once, stays
 * small while the answer is on its way, and comes back when it is the person's turn to draw again.
 */
@Composable
private fun roomForDrawing(conversation: Conversation): Room {
    val decides = conversation.isBuilding || conversation.open.let { it != null && it !is BuilderEvent.Ask }
    var small by rememberSaveable { mutableStateOf(decides) }
    LaunchedEffect(decides, conversation.working == null) {
        if (decides) small = true else if (conversation.working == null) small = false
    }
    // What the person asked for with a tap, until the next card decides again. Large text leaves room for little else.
    var asked by rememberSaveable(small) { mutableStateOf<Boolean?>(null) }
    return Room(asked ?: (small || LocalDensity.current.fontScale >= LARGE_TEXT)) { asked = false }
}

/** The one large screen, as it fades in over the talk and out again. */
@Stable
private class Cover(large: Boolean) {
    val alpha = Animatable(if (large) 1f else 0f)

    /** Its picture is there. */
    var pictured by mutableStateOf(false)

    /** Nothing under it can be seen. */
    val isWhole by derivedStateOf { alpha.value >= 1f }
    val isThere by derivedStateOf { alpha.value > 0f }
}

@Composable
private fun rememberCover(large: Boolean): Cover {
    val still = reducedMotion()
    val cover = remember { Cover(large) }
    LaunchedEffect(large) {
        if (large) withTimeoutOrNull(PICTURE_WAIT) { snapshotFlow { cover.pictured }.first { it } }
        val to = if (large) 1f else 0f
        if (still) cover.alpha.snapTo(to) else cover.alpha.animateTo(to, Motion.move())
        if (!large) cover.pictured = false
    }
    return cover
}

/** @param below how much room it leaves at the bottom, in pixels. It is asked with every measure. */
@Composable
private fun OverEverything(cover: Cover, below: () -> Int, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier
        .layout { measurable, constraints ->
            val height = (constraints.maxHeight - below()).coerceAtLeast(0)
            val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        .graphicsLayer { alpha = cover.alpha.value }
        .background(MaterialTheme.colorScheme.background)
        // A touch beside the drawing doesn't reach the talk under it.
        .pointerInput(Unit) { },
    content = content,
)

internal const val START_HINT = "An app that…"

/** The top bar of a chat in which nothing has been sent. */
private const val NEW_APP = "New app"

/** How long the large drawing waits for its picture before it comes in without it, in milliseconds. */
private const val PICTURE_WAIT = 300L

/** Said once on a screen, wherever the answers come from a stand-in. */
internal const val DEMO_NOTE = "Demo. Answers are prepared."

/**
 * The few moments of a chat that are felt, each one once: an install that worked, and a build that stopped by itself
 * or needs a decision. Nothing is felt for what was already there when the chat opened, or again after the screen turns.
 */
@Composable
private fun Felt(project: Project, install: InstallState) {
    val haptics = rememberHaptics()
    val done = install is InstallState.Done
    var installed by rememberSaveable { mutableStateOf(done) }
    LaunchedEffect(done) {
        if (done && !installed) haptics.confirm()
        installed = done
    }
    var known by rememberSaveable { mutableIntStateOf(project.lastEventId) }
    LaunchedEffect(project.lastEventId) {
        val news = project.events.filter { it.id > known }
        known = project.lastEventId
        if (news.any { it is BuilderEvent.Question || it is BuilderEvent.Stopped && it.reason !in OWN_STOPS })
            haptics.reject()
    }
}

/** Stops that the person asked for. */
private val OWN_STOPS = setOf(BuilderEvent.StopReason.CANCELLED, BuilderEvent.StopReason.DISCARDED)

/** In dp. A phone on its side is shorter than this. */
private const val SHORT_SCREEN = 480
