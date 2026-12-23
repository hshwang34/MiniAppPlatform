package dev.miniapp.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.QuietButton
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Support
import dev.miniapp.studio.connection.BuilderEvent

/**
 * The chat for one project.
 *
 * @param projectKey a new one from [ProjectStore.newKey], or that of a project.
 */
@Composable
internal fun StudioScreen(studio: Studio, projectKey: String, onBack: () -> Unit, onPair: () -> Unit) {
    val connection = studio.connection(projectKey)
    if (connection == null) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column {
                TopBar("New app", demo = false, onBack)
                Text(
                    "Studio isn't connected to a computer yet, so it can't make apps in this version.",
                    Modifier.padding(16.dp),
                )
            }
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
private fun FollowPairing(pairing: Pairing, sync: ProjectSync) {
    val link by sync.link.collectAsStateWithLifecycle()
    LaunchedEffect(link) { if (link == Link.NOT_PAIRED) pairing.check() }
    val usable = pairing.state.collectAsStateWithLifecycle().value?.isUsable == true
    LaunchedEffect(usable) { if (usable) sync.retryNow() }
}

@Composable
internal fun StudioChat(
    model: StudioModel,
    dictation: Dictation,
    onBack: () -> Unit,
    onPair: () -> Unit,
) {
    // Blank for the moment that it takes to read the project.
    val project = model.project.collectAsStateWithLifecycle().value ?: return
    val conversation = remember(project) { Conversation(project) }
    val install by model.install.collectAsStateWithLifecycle()
    // What it says now, or what it was when this project last heard from it.
    val scripted = model.sync.scripted.collectAsStateWithLifecycle().value ?: (model.isOnPhone || project.scripted)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.imePadding()) {
            TopBar(if (conversation.items.isEmpty()) "New app" else project.title, scripted, onBack)
            Thread(model, project, conversation, install, Modifier.weight(1f))
            Composer(model, dictation, conversation, project.draft.photos, scripted, onPair)
        }
    }
}

@Composable
internal fun TopBar(title: String, demo: Boolean, onBack: () -> Unit) = Row(
    Modifier.fillMaxWidth()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .heightIn(min = 56.dp).padding(start = 4.dp, end = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    IconAction(R.drawable.ic_studio_back, "Back", onClick = onBack)
    Column(Modifier.weight(1f).padding(start = 4.dp)) {
        Heading(title)
        if (demo) Support("Demo, not real AI. Its answers are prepared and don't follow your words.")
    }
}

@Composable
private fun Thread(
    model: StudioModel,
    project: Project,
    conversation: Conversation,
    install: InstallState,
    modifier: Modifier,
) {
    val list = rememberLazyListState()
    val extra = if (conversation.working != null || project.gone) 1 else 0
    val count = conversation.items.size + extra
    LaunchedEffect(count, conversation.open?.id) { if (count > 0) list.animateScrollToItem(count - 1) }
    LazyColumn(
        modifier.fillMaxWidth().testTag("thread")
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        state = list,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (count == 0) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Heading("What do you want to make?", style = MaterialTheme.typography.headlineLarge)
                Text("Describe it in your own words. A photo of something you already use helps.")
            }
        }
        items(conversation.items, key = { it.id }) { ChatItemView(it, model, project, install) }
        if (conversation.working != null) item("working") { Working(conversation, model::stop) }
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

/** Unfinished work, so it has the frame of a draft. It never claims how much is left. */
@Composable
private fun Working(conversation: Conversation, onStop: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(9.dp).draftFrame().padding(16.dp),
    Arrangement.spacedBy(12.dp),
) {
    PlainText(conversation.working.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (conversation.canStop) {
        Support("You can leave this screen. Your computer goes on working.")
        QuietButton("Stop building", onStop)
    }
}

@Composable
private fun Composer(
    model: StudioModel,
    dictation: Dictation,
    conversation: Conversation,
    photos: List<String>,
    scripted: Boolean,
    onPair: () -> Unit,
) {
    val resolver = LocalContext.current.contentResolver
    val focus = LocalFocusManager.current
    val adding by model.addingPhotos.collectAsStateWithLifecycle()
    val photoProblem by model.photoProblem.collectAsStateWithLifecycle()
    val hasWords = model.message.text.isNotBlank()
    val link by model.sync.link.collectAsStateWithLifecycle()
    val notice by model.sync.notice.collectAsStateWithLifecycle()
    val storageFailed by model.storageFailed.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            ).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp),
    ) {
        if (storageFailed) Support("This phone couldn't save your work. Free some space, then open this again.")
        if (link != Link.FINE) Row(
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Support(
                if (link == Link.LOST) "Can't reach your computer. Trying again. Nothing you sent is lost."
                else "This phone isn't paired with your computer. Pair them to go on. Nothing you sent is lost.",
                Modifier.weight(1f),
            )
            if (link == Link.LOST) SmallButton("Try now", model.sync::retryNow) else SmallButton("Pair", onPair)
        }
        notice?.let { why ->
            Row(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                Support(why.words, Modifier.weight(1f))
                SmallButton("Dismiss", onClick = { model.sync.notice.value = null })
            }
        }
        val dictating by dictation.state.collectAsStateWithLifecycle()
        // The microphone is never left on behind another app.
        LifecycleStartEffect(dictation) { onStopOrDispose { dictation.leave() } }
        (dictating as? DictationState.Problem)?.let { DictationTrouble(it.kind, dictation::dismissProblem) }
        (dictating as? DictationState.Listening)?.let {
            // Takes the place of the field and of Send, so that nothing unfinished can be sent.
            Listening(it, model.message.text.toString(), dictation.service, dictation::stop)
            return@Column
        }
        DraftPhotos(model, photos, conversation.photos, adding, hasWords, scripted)
        photoProblem?.let { Support(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        MessageField(model, conversation)
        Row(verticalAlignment = Alignment.CenterVertically) {
            AddPhotosButton(enabled = !adding && photos.size < MAX_PHOTOS) { model.addPhotos(it, resolver) }
            DictateButton(dictation, model::addWords)
            Box(Modifier.weight(1f))
            SwitchableIcon(
                R.drawable.ic_studio_send, "Send",
                enabled = conversation.canWrite && hasWords && !adding,
                onClick = {
                    model.send()
                    // What comes next is something to look at, and the keyboard would cover most of it.
                    focus.clearFocus()
                },
            )
        }
    }
}

private val Notice.words
    get() = when (this) {
        Notice.BUSY -> "It is still working, so your message is back in the field. Stop it first, or wait."
        Notice.TOO_LATE -> "That choice was already closed. Nothing changed."
        Notice.TOO_LARGE -> "That was too large to send. Try fewer photos."
        Notice.TOO_MANY -> "Your computer has too much to do right now. Try again in a while."
        Notice.NOT_TAKEN -> "Your computer didn't take that. Nothing changed."
    }

@Composable
private fun MessageField(model: StudioModel, conversation: Conversation) {
    // Large text needs the room for the conversation.
    val lines = if (LocalDensity.current.fontScale >= 1.5f) 2 else 5
    val label = when {
        conversation.items.isEmpty() -> "Describe your app"
        conversation.open is BuilderEvent.Layouts -> "Or ask for something else"
        else -> "Reply or change something"
    }
    BasicTextField(
        model.message,
        Modifier.fillMaxWidth().semantics { contentDescription = label },
        inputTransformation = InputTransformation.maxLengthTrim(MAX_TEXT),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        lineLimits = TextFieldLineLimits.MultiLine(1, lines),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
        decorator = { field ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium)
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                    .padding(16.dp),
                Alignment.CenterStart,
            ) {
                if (model.message.text.isEmpty()) {
                    Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                field()
            }
        },
    )
}
