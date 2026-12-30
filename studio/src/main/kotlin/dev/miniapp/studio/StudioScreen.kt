package dev.miniapp.studio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.Canvas
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.Size as Sizes
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.reducedMotion
import dev.miniapp.design.rememberHaptics
import dev.miniapp.screens.Drawing
import dev.miniapp.screens.Frame
import dev.miniapp.screens.SmallButton
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
    LaunchedEffect(project.lastEventId) { model.arrived(inFront = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    // What it says now, or what it was when this project last heard from it.
    val scripted = model.sync.scripted.collectAsStateWithLifecycle().value ?: (model.isOnPhone || project.scripted)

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
            if (conversation.canFinish && shown != null && !project.isUsedUp) SmallButton("Finish", { model.finish(shown.draft.version) }, "Finish. You check it before anything is built")
        },
    ) {
        // Read every time and not only while typing. Inside the condition, Compose made everything below again when the
        // keyboard opened. That took the focus from the message field, and the keyboard closed.
        val density = LocalDensity.current
        val height = LocalConfiguration.current.screenHeightDp
        val typing = WindowInsets.ime.getBottom(density) > 0
        // Without room the keyboard would push the message field out, which closes the keyboard, and so on for ever.
        // Each answer still says that it comes from the demo.
        val onlyTalk = typing && (density.fontScale >= LARGE_TEXT || height < SHORT_SCREEN)
        if (scripted && !onlyTalk) Support(
            DEMO_NOTE,
            Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp),
        )
        // On a phone on its side the drawing is beside the talk. Above it, it would leave no room for the message field.
        val beside = height < SHORT_SCREEN
        // A card that waits for a decision, and the build, need the room more than the drawing does. It gives way once,
        // stays small while the answer is on its way, and comes back when it is the person's turn to draw again.
        val decides = conversation.isBuilding || conversation.open.let { it != null && it !is BuilderEvent.Ask }
        var small by rememberSaveable { mutableStateOf(decides) }
        LaunchedEffect(decides, conversation.working == null) {
            if (decides) small = true else if (conversation.working == null) small = false
        }
        // What the person asked for with a tap, until the next card decides again. Large text leaves room for little else.
        var asked by rememberSaveable(small) { mutableStateOf<Boolean?>(null) }
        val slim = !beside && (asked ?: (small || density.fontScale >= LARGE_TEXT))
        // Upright, the one large screen lies over the drawings and the talk and fades in, once its picture is there.
        // What is under it stays drawn until it covers everything, so no frame in between is empty.
        val large = closer && !beside
        val still = reducedMotion()
        val cover = remember { Animatable(if (large) 1f else 0f) }
        var pictured by remember { mutableStateOf(false) }
        LaunchedEffect(large) {
            if (large) withTimeoutOrNull(PICTURE_WAIT) { snapshotFlow { pictured }.first { it } }
            val to = if (large) 1f else 0f
            if (still) cover.snapTo(to) else cover.animateTo(to, Motion.move())
            if (!large) pictured = false
        }
        val covered by remember { derivedStateOf { cover.value >= 1f } }
        val covers by remember { derivedStateOf { cover.value > 0f } }
        // Under the large screen there is nothing to see, to tap or to read aloud.
        val under = !large || !covered
        val drawing: @Composable ColumnScope.() -> Unit = {
            if (shown != null) {
                if (closer && beside) Closer(shown, model, look)
                // Its own ground, above the talk, so that nothing of the talk shows around the drawings.
                else if (!onlyTalk && under) Settling(slim, Modifier.fillMaxWidth().zIndex(1f).background(MaterialTheme.colorScheme.background)) {
                    if (slim) DraftStrip(shown, model) { asked = false }
                    else Column { DraftAtTheTop(shown, conversation.drafts, model, look, typing) }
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
                        if (closer) Modifier.weight(1f) else Modifier.weight(1f).verticalScroll(rememberScrollState()), content = drawing,
                    )
                    Column(Modifier.weight(1f)) {
                        if (under) Thread(model, project, conversation, install, look, Modifier.weight(1f))
                        else Spacer(Modifier.weight(1f))
                        Column(Modifier.onSizeChanged { field = it.height }) {
                            if (conversation.working != null) Working(conversation, model::stop)
                            Composer(
                                model, dictation, conversation, project.draft.photos, scripted, onPair,
                                hint = when {
                                    conversation.items.isEmpty() -> START_HINT
                                    shown?.part != null -> "Say what to change about it"
                                    shown != null && !shown.isNewest -> "Say what to change in drawing ${shown.number}"
                                    conversation.open is BuilderEvent.Ask -> "Or say it in your own words"
                                    conversation.open is BuilderEvent.Similar -> "Or say what yours should do"
                                    conversation.open is BuilderEvent.Layouts -> "Or ask for something else"
                                    shown != null && conversation.canWrite -> "Say what to change"
                                    else -> "Reply or change something"
                                },
                                // On a phone on its side, a little more space would push the words out of the field.
                                modifier = Modifier.padding(horizontal = Space.L.dp, vertical = if (onlyTalk) Space.XS.dp else Space.S.dp),
                                about = shown?.takeIf { it.part != null || !it.isNewest || partRoom }?.let { { AboutWords(it, look, large = closer) } },
                                // There would be nobody to answer.
                                canWrite = !project.isUsedUp,
                                // An empty chat is for writing, so the keyboard is there. A chat with words in it is for reading.
                                writesFirst = conversation.items.isEmpty(),
                            ) { model.send(shown?.about(closer)) }
                        }
                    }
                }
            }
            if ((large || covers) && shown != null) Column(
                Modifier
                    .layout { measurable, constraints ->
                        val height = (constraints.maxHeight - maxOf(field, held)).coerceAtLeast(0)
                        val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    }
                    .graphicsLayer { alpha = cover.value }
                    .background(MaterialTheme.colorScheme.background)
                    // A touch beside the drawing doesn't reach the talk under it.
                    .pointerInput(Unit) { },
            ) { Closer(shown, model, look) { pictured = true } }
        }
    }
}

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
        if (news.any { it is BuilderEvent.Question || it is BuilderEvent.Stopped && it.reason !in OWN_STOPS }) haptics.reject()
    }
}

/** Stops that the person asked for. */
private val OWN_STOPS = setOf(BuilderEvent.StopReason.CANCELLED, BuilderEvent.StopReason.DISCARDED)

/** In dp. A phone on its side is shorter than this. */
private const val SHORT_SCREEN = 480

@Composable
private fun Thread(
    model: StudioModel,
    project: Project,
    conversation: Conversation,
    install: InstallState,
    look: Look,
    modifier: Modifier,
) {
    val list = rememberLazyListState()
    val count = conversation.items.size + if (project.gone) 1 else 0
    val last = conversation.items.lastOrNull()
    // A card that waits for the person shows its action, which is at its end. The drawings above already show its top.
    val waits = last is ChatItem.FromBuilder && (last.open || last.event is BuilderEvent.Ready && last.newest)
    val held by list.interactionSource.collectIsDraggedAsState()
    val finger by rememberUpdatedState(held)
    var opened by remember { mutableStateOf(false) }
    // One scroll for each arrival: a new last item, a card that opens, and a card that grows, as it does with what
    // became of an install.
    LaunchedEffect(last?.id, count, waits, install::class) {
        if (count == 0) return@LaunchedEffect
        // The last place in the list is the end of the talk. Any other item is shown from its top.
        val to = if (waits) count else count - 1
        when {
            // What was there when the chat opened is simply there.
            !opened -> {
                opened = true
                list.scrollToItem(to)
            }
            // A finger on the talk decides where it is.
            !finger -> {
                list.animateScrollToItem(to)
                // Sending closes the keyboard, and the room for the talk changes under the words that were just sent.
                // They stay in view while it does.
                if (last is ChatItem.FromPerson) withTimeoutOrNull(KEYBOARD_LEAVES) {
                    snapshotFlow { list.layoutInfo.viewportSize }.drop(1).collectLatest { list.animateScrollToItem(to) }
                }
            }
        }
    }
    // The room for the talk changes after the words have arrived: the drawings above unfold with a spring, the keyboard
    // comes, a line about the work appears. A talk that rested at its end keeps its end in view, by as much as the room
    // shrank. This is no scroll of its own, so it never stops one that is under way.
    LaunchedEffect(list) {
        var height = -1
        var items = 0
        var atEnd = false
        snapshotFlow { Triple(list.layoutInfo.viewportSize.height, list.canScrollForward, list.layoutInfo.totalItemsCount) }.collect { (now, more, total) ->
            if (atEnd && now < height && !finger) list.dispatchRawDelta((height - now).toFloat())
            // While the room goes on shrinking, the talk is one frame behind its end and still belongs there. A new
            // item is another matter: it is shown from its top, by the scroll above.
            atEnd = !more || atEnd && now != height && total == items
            height = now
            items = total
        }
    }
    // A card at the end that changes its height, as one does that closes after a choice or turns into the installed app,
    // has no new item for the scroll above to go to. A talk that rested at its end is measured from its end again, in
    // the same frame, so the card never stands cut off or leaves older words in its place for a moment.
    val rested = remember { Rested() }
    if (opened && count > 0 && count == rested.count && (conversation !== rested.conversation || install != rested.install) &&
        !finger && Snapshot.withoutReadObservation { !list.canScrollForward && !list.isScrollInProgress }
    ) list.requestScrollToItem(count)
    rested.count = count
    rested.conversation = conversation
    rested.install = install
    val still = reducedMotion()
    // Words that were already here appear at once when the person comes back.
    var read by rememberSaveable { mutableIntStateOf(project.lastEventId) }
    LaunchedEffect(project.lastEventId) {
        delay(100)
        read = project.lastEventId
    }
    // What is here when the chat opens, or the screen turns, is not new.
    val arrivals = remember { Arrivals(conversation.items.map { it.id }) }
    LaunchedEffect(conversation.items.lastOrNull()?.id, conversation.items.size) {
        delay(100)
        arrivals.seen(conversation.items.map { it.id })
    }
    LazyColumn(
        modifier.fillMaxWidth().softEdges(MaterialTheme.colorScheme.background).testTag("thread"),
        state = list,
        // With the place after the last item, the end of the talk rests well clear of the soft edge.
        contentPadding = PaddingValues(Space.L.dp),
        verticalArrangement = Arrangement.spacedBy(Space.L.dp),
    ) {
        if (count == 0) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Heading("What do you want to make?", style = MaterialTheme.typography.headlineLarge)
                Text("Say it in your own words. A photo helps.")
            }
        }
        // A card that closes is another item than the open one, so the one fades out as the other fades in.
        itemsIndexed(conversation.items, key = { _, item -> if (item is ChatItem.FromBuilder && item.open) "${item.id}-open" else item.id }) { i, item ->
            // The person's own words come in when they are sent, and not again when the builder confirms them.
            val enters = arrivals.isNew(item.id) && (item !is ChatItem.FromPerson || item.sending)
            val scene = Scene(
                model, project, conversation, install, look,
                fresh = item is ChatItem.FromBuilder && item.event.id > read,
                startsRun = conversation.items.getOrNull(i - 1) !is ChatItem.FromBuilder,
                enters = enters,
            )
            // What leaves fades, and what stays glides to its new place. A new item has its own way in. The person's
            // words never fade: once the builder has them they are another item with the same look, and must not blink.
            val fades = item !is ChatItem.FromPerson
            val moving = if (still) Modifier else Modifier.animateItem(
                fadeInSpec = if (fades && !enters) Motion.move<Float>() else null,
                placementSpec = Motion.settle(IntOffset.VisibilityThreshold),
                fadeOutSpec = if (fades) Motion.move<Float>() else null,
            )
            Box(moving) { ChatItemView(item, scene) }
        }
        if (project.gone) item("gone") {
            SpacedPanel {
                Text("Your computer no longer has this app, so it can't be changed here.")
                Text(
                    if (project.installed != null) "The installed app still works. To change it, start a new app."
                    else "Start a new app to go on. You can copy your words from here.",
                )
            }
        }
        // Scrolling here shows the end of the last card, however tall it is.
        if (count > 0) item("end") { Spacer(Modifier.height(1.dp)) }
    }
}

/** What the talk showed when it was last put together. Not state: it only tells one change from the next. */
private class Rested {
    var count = 0
    var conversation: Conversation? = null
    var install: InstallState? = null
}

/** Longer than the keyboard takes to leave, in milliseconds. */
private const val KEYBOARD_LEAVES = 1_000L

/**
 * The drawings above the talk. When they change between large and [slim], the height of this whole area follows once,
 * with one spring, and the talk below moves with it. Any other change of height, such as the keyboard's, is taken at once.
 */
@Composable
private fun Settling(slim: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val still = reducedMotion()
    val scope = rememberCoroutineScope()
    val height = remember { Animatable(0f) }
    val was = remember { Was() }
    Layout(content, modifier.clipToBounds()) { measurables, constraints ->
        val inside = measurables.map { it.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)) }
        val full = inside.maxOfOrNull { it.height } ?: 0
        val to = full.toFloat()
        if (was.slim != null && was.slim != slim && !still) {
            // Until the spring has begun, this is as high as it was.
            val from = if (was.moving && was.begun) height.value else was.height.toFloat()
            was.moving = true
            was.begun = false
            was.from = from.roundToInt()
            was.to = to
            scope.launch {
                height.snapTo(from)
                was.begun = true
                height.animateTo(to, Motion.settle(1f))
                was.moving = false
            }
        } else if (was.moving && was.to != to) {
            // What is inside changed on the way. The same spring goes on to the new height.
            was.to = to
            scope.launch {
                height.animateTo(to, Motion.settle(1f))
                was.moving = false
            }
        }
        was.slim = slim
        // Read every time, so that the spring asks for a new measure.
        val sprung = height.value.roundToInt()
        val now = if (!was.moving) full else if (was.begun) sprung else was.from
        if (!was.moving) was.height = full
        layout(inside.maxOfOrNull { it.width } ?: constraints.minWidth, now.coerceIn(0, constraints.maxHeight)) { inside.forEach { it.place(0, 0) } }
    }
}

/** What [Settling] measured last. Not state: only the spring asks for a new measure. */
private class Was {
    var slim: Boolean? = null
    var height = 0
    var moving = false
    var begun = false
    var from = 0
    var to = 0f
}

/** The talk fades out at its top and bottom edge, so that a line is never cut in half under what stays in place. */
private fun Modifier.softEdges(ground: Color) = drawWithContent {
    drawContent()
    val edge = SOFT_EDGE.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(ground, Color.Transparent), 0f, edge), size = Size(size.width, edge))
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, ground), size.height - edge, size.height),
        Offset(0f, size.height - edge), Size(size.width, edge),
    )
}

/** Less than the space around the talk, so nothing is faint while it rests at either end. */
private const val SOFT_EDGE = 12

/**
 * What is happening now, with the pencil line of something unfinished. While an app is built, the steps that the
 * builder has left behind stand above it. It never claims how much is left, and it is as high with one step as with many.
 */
@Composable
private fun Working(conversation: Conversation, onStop: () -> Unit) {
    if (!conversation.isBuilding) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.L.dp, vertical = Space.S.dp),
            Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically,
        ) {
            Drawing()
            PlainText(conversation.working.orEmpty(), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
            if (conversation.canStop) SmallButton("Stop", onStop)
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.L.dp, vertical = Space.S.dp)
            .background(LocalPlatformColors.current.sheet, MaterialTheme.shapes.large).padding(Space.L.dp),
        Arrangement.spacedBy(Space.S.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Building", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            conversation.buildStarted?.let { Elapsed(it) }
        }
        Steps(conversation.finished, conversation.working.orEmpty(), Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(Space.M.dp), verticalAlignment = Alignment.CenterVertically) {
            Support("You can leave. It keeps building.", Modifier.weight(1f))
            if (conversation.canStop) SmallButton("Stop", onStop)
        }
    }
}

/** How many steps of a build are in view: the one that is going on, and the last ones before it. */
private const val STEPS_SHOWN = 3

/**
 * The steps of a build, as the builder reported them and in its order. They fill the rows from the top. Once the rows
 * are full, each step moves up one place as the next begins. The room for all rows is there from the start.
 */
@Composable
private fun Steps(finished: List<String>, now: String, modifier: Modifier) {
    val style = MaterialTheme.typography.bodyLarge
    val row = with(LocalDensity.current) { maxOf(style.lineHeight.takeIf { it.isSp }?.toDp() ?: 24.dp, 24.dp) + Space.S.dp }
    val rowPx = with(LocalDensity.current) { row.toPx() }
    // Follows the number of steps, so the rows glide up one place and never jump.
    val at = remember { Animatable(finished.size.toFloat()) }
    LaunchedEffect(finished.size) { at.animateTo(finished.size.toFloat(), Motion.settle()) }
    Box(modifier.height(row * STEPS_SHOWN).clipToBounds()) {
        // One more than fits, so that the row that leaves is still there while it goes.
        val first = (finished.size - STEPS_SHOWN).coerceAtLeast(0)
        // Each step keeps its row from the time it is going on, so its check can be drawn in when it is done.
        for (i in first..finished.size) key(i) {
            Step(
                finished.getOrNull(i) ?: now, done = i < finished.size,
                Modifier.fillMaxWidth().height(row)
                    .graphicsLayer { translationY = (i - (at.value - (STEPS_SHOWN - 1)).coerceAtLeast(0f)) * rowPx },
            )
        }
    }
}

/** One step. What is going on has the working line and is read aloud. What is behind it has a check, in ink. */
@Composable
private fun Step(text: String, done: Boolean, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
    val ink = LocalPlatformColors.current.ink
    val still = reducedMotion()
    // A step that was already behind when the chat opened has its check at once.
    val checked = remember { Animatable(if (done || still) 1f else 0f) }
    LaunchedEffect(done) { if (done) checked.animateTo(1f, Motion.inkIn()) }
    Box(Modifier.width(STEP_MARK.dp), Alignment.CenterStart) {
        if (done) Canvas(Modifier.size(20.dp).semantics { contentDescription = "Done" }) {
            val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val check = Path().apply {
                moveTo(size.width * 0.2f, size.height * 0.55f)
                lineTo(size.width * 0.42f, size.height * 0.75f)
                lineTo(size.width * 0.8f, size.height * 0.3f)
            }
            drawPath(check, ink, checked.value, stroke)
        } else Drawing(28.dp)
    }
    PlainText(
        text, if (done) Modifier.weight(1f) else Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        maxLines = 1,
    )
}

/** Room for the check or the working line, so that all steps begin at the same place. */
private const val STEP_MARK = 40

/**
 * How long the build has taken, in whole minutes, so that it changes rarely. Nothing in the first minute, and nothing
 * when the phone's clock makes no sense of it.
 */
@Composable
private fun Elapsed(started: Long) {
    val minutes by produceState(minutesSince(started), started) {
        while (true) {
            delay(MINUTE - (System.currentTimeMillis() - started).mod(MINUTE) + 50)
            value = minutesSince(started)
        }
    }
    if (minutes in 1..MAX_MINUTES) Support("$minutes min", Modifier.semantics { contentDescription = "Building for $minutes min" })
}

private fun minutesSince(started: Long) = (System.currentTimeMillis() - started).floorDiv(MINUTE)

private const val MINUTE = 60_000L

/** Longer than any build may take. A time beyond it belongs to a build that this phone lost track of. */
private const val MAX_MINUTES = 60L
