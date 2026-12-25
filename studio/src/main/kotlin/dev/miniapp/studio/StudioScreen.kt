package dev.miniapp.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.miniapp.design.Heading
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.screens.Drawing
import dev.miniapp.screens.Frame
import dev.miniapp.screens.SmallButton
import dev.miniapp.studio.connection.BuilderEvent
import kotlinx.coroutines.delay

/**
 * The chat for one project.
 *
 * @param projectKey a new one from [ProjectStore.newKey], or that of a project.
 */
@Composable
internal fun StudioScreen(studio: Studio, projectKey: String, onBack: () -> Unit, onPair: () -> Unit) {
    val connection = studio.connection(projectKey)
    if (connection == null) {
        Frame("New app", onBack) {
            Text("Studio isn't connected to a computer yet, so it can't make apps in this version.", Modifier.padding(Space.L.dp))
        }
        return
    }
    val model = viewModel(key = "studio-$projectKey") { StudioModel(studio, connection, projectKey) }
    val context = LocalContext.current.applicationContext
    val dictation = remember(studio) { studio.dictation(context) }
    if (!ProjectStore.isDemo(projectKey)) studio.pairing?.let { FollowPairing(it, model.sync) }
    StudioChat(model, dictation, onBack, onPair)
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
    // What it says now, or what it was when this project last heard from it.
    val scripted = model.sync.scripted.collectAsStateWithLifecycle().value ?: (model.isOnPhone || project.scripted)

    val look = rememberLook(conversation.drafts.size)
    val shown = look.at(conversation)
    // Something to decide is never hidden behind the drawing.
    val closer = look.isCloser && shown?.screen != null && conversation.open == null
    BackHandler(closer) { look.isCloser = false }
    Frame(
        if (conversation.items.isEmpty()) "New app" else project.title,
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
            "Demo, not real AI. Its answers are prepared and don't follow your words.",
            Modifier.padding(horizontal = Space.L.dp).padding(bottom = Space.S.dp),
        )
        // On a phone on its side the drawing is beside the talk. Above it, it would leave no room for the message field.
        val beside = height < SHORT_SCREEN
        val drawing: @Composable ColumnScope.() -> Unit = {
            if (shown != null) {
                if (closer) Closer(shown, model, look) else if (!onlyTalk) DraftAtTheTop(shown, conversation.drafts, model, look, typing)
            }
        }
        if (!beside) drawing()
        // The field is always at the same place in here, so nothing takes the focus from it.
        Row(if (closer && !beside) Modifier else Modifier.weight(1f)) {
            if (beside && shown != null && !onlyTalk) Column(
                if (closer) Modifier.weight(1f) else Modifier.weight(1f).verticalScroll(rememberScrollState()), content = drawing,
            )
            Column(Modifier.weight(1f)) {
                if (!closer || beside) Thread(model, project, conversation, install, look, Modifier.weight(1f))
                if (conversation.working != null) Working(conversation, model::stop)
                Composer(
                    model, dictation, conversation, project.draft.photos, scripted, onPair,
                    hint = when {
                        conversation.items.isEmpty() -> START_HINT
                        shown?.part != null -> "Say what to change about it"
                        shown != null && !shown.isNewest -> "Say what to change in version ${shown.number}"
                        conversation.open is BuilderEvent.Ask -> "Or say it in your own words"
                        conversation.open is BuilderEvent.Similar -> "Or say what yours should do"
                        conversation.open is BuilderEvent.Layouts -> "Or ask for something else"
                        shown != null && conversation.canWrite -> "Say what to change, or tap the drawing"
                        else -> "Reply or change something"
                    },
                    // On a phone on its side, a little more space would push the words out of the field.
                    modifier = Modifier.padding(horizontal = Space.L.dp, vertical = if (onlyTalk) Space.XS.dp else Space.S.dp),
                    about = shown?.takeIf { it.part != null || !it.isNewest }?.let { { AboutWords(it, look) } },
                    // There would be nobody to answer.
                    canWrite = !project.isUsedUp,
                ) { model.send(shown?.about(closer)) }
            }
        }
    }
}

internal const val START_HINT = "An app that…"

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
    LaunchedEffect(count, conversation.open?.id) { if (count > 0) list.animateScrollToItem(count - 1) }
    // Words that were already here appear at once when the person comes back.
    var read by rememberSaveable { mutableIntStateOf(project.lastEventId) }
    LaunchedEffect(project.lastEventId) {
        delay(100)
        read = project.lastEventId
    }
    LazyColumn(
        modifier.fillMaxWidth().testTag("thread"),
        state = list,
        contentPadding = PaddingValues(Space.L.dp),
        verticalArrangement = Arrangement.spacedBy(Space.L.dp),
    ) {
        if (count == 0) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Heading("What do you want to make?", style = MaterialTheme.typography.headlineLarge)
                Text("Describe it in your own words. A photo of something you already use helps.")
            }
        }
        itemsIndexed(conversation.items, key = { _, item -> item.id }) { i, item ->
            val scene = Scene(
                model, project, conversation, install, look,
                fresh = item is ChatItem.FromBuilder && item.event.id > read,
                startsRun = conversation.items.getOrNull(i - 1) !is ChatItem.FromBuilder,
            )
            ChatItemView(item, scene)
        }
        if (project.gone) item("gone") {
            SpacedPanel {
                Text("Your computer no longer has this project, so it can't be changed here.")
                Text(
                    if (project.installed != null) "The app you installed still works." +
                        " To change it, start a new app and describe what you want."
                    else "Start a new app to go on. You can copy your words from here.",
                )
            }
        }
    }
}

/** What is happening now, with the pencil line of something unfinished. It never claims how much is left. */
@Composable
private fun Working(conversation: Conversation, onStop: () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.L.dp, vertical = Space.S.dp), Arrangement.spacedBy(Space.XS.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.M.dp), verticalAlignment = Alignment.CenterVertically) {
            Drawing()
            PlainText(conversation.working.orEmpty(), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
            if (conversation.canStop) SmallButton(if (conversation.isDesigning) "Stop" else "Stop building", onStop)
        }
        if (conversation.canStop && !conversation.isDesigning) Support("You can leave this screen. Your computer goes on working.")
    }
