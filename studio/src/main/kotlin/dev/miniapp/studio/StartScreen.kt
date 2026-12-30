package dev.miniapp.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.WideButton
import dev.miniapp.design.buttonColors
import dev.miniapp.design.lastShown
import dev.miniapp.design.rememberHaptics
import dev.miniapp.screens.BottomPanel
import dev.miniapp.screens.Frame
import dev.miniapp.screens.Place
import dev.miniapp.screens.PlacesBar
import dev.miniapp.screens.Scrolling
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.StartedRow
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.safe
import java.io.IOException
import kotlinx.coroutines.launch

/**
 * Where a new app starts: say it, or go on with a draft. It is one of the four places, and the others are the
 * platform's. Apps that are finished aren't listed: an app is changed from its tile on Home, which opens its chat.
 */
@Composable
internal fun StartScreen(
    studio: Studio,
    onPlace: (Place) -> Unit,
    onPair: () -> Unit,
    onOpen: (projectKey: String) -> Unit,
) {
    val projects by studio.store.all.collectAsStateWithLifecycle(null)
    val known by studio.installedKnown.collectAsStateWithLifecycle()
    val pairing = studio.pairing?.state?.collectAsStateWithLifecycle()?.value
    // Chats that were removed here. The list can still hold one for a moment.
    val gone = remember { mutableStateListOf<String>() }
    // The project that the words in the box belong to. Words that were never sent are still in it.
    var idea by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(projects, idea) {
        val all = projects?.filter { it.key !in gone } ?: return@LaunchedEffect
        if (idea != null && all.none { it.key == idea && !it.isUnsent }) return@LaunchedEffect
        idea = all.firstOrNull { it.isUnsent && !ProjectStore.isDemo(it.key) }?.key ?: ProjectStore.newKey()
    }
    // Someone who comes back from a chat still has its key here until the effect has run. Words that were handed over
    // must not end up in that chat.
    val box = idea?.takeIf { key -> projects?.none { it.key == key && !it.isUnsent } == true }
    val canStart = pairing?.isUsable == true
    val noChat by studio.noChat.collectAsStateWithLifecycle()
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Frame("", bar = true) {
            Scrolling {
                Heading(
                    "What do you want to make?",
                    Modifier.padding(bottom = Space.L.dp),
                    MaterialTheme.typography.headlineLarge,
                )
                // What is kept on the phone is read first. Everything under the question then comes in together.
                if (projects != null && (studio.pairing == null || pairing != null)) Entrance(fresh = true) {
                    Column {
                        // Change was chosen on Home for an app that has no chat on this phone.
                        noChat?.let { name ->
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = Space.L.dp),
                                Arrangement.spacedBy(Space.S.dp),
                                Alignment.CenterVertically,
                            ) {
                                Support(
                                    "${name.ifBlank { "That app" }} has no chat on this phone, so it can't be changed here.",
                                    Modifier.weight(1f),
                                )
                                SmallButton("OK", { studio.noChat.value = null })
                            }
                        }
                        if (canStart) box?.let { IdeaBox(studio, it, onPair, onOpen) }
                        else NotConnected(studio, pairing, onPair, onOpen)
                    }
                }
                // Only once the platform has said which apps are still there, so no row shows one that was removed.
                val others = projects?.takeIf { known }?.filter { it.key !in gone && (it.key != idea || !canStart) }
                if (others != null) Entrance(fresh = true) {
                    Column {
                        // Only what is still being made. A finished app is on Home, and is changed from there.
                        Started("Drafts", others.filterNot { it.isFinished }, studio, onOpen) { removing = it }
                        if (canStart) Row(
                            Modifier.fillMaxWidth().padding(top = Space.L.dp),
                            Arrangement.spacedBy(Space.S.dp),
                            Alignment.CenterVertically,
                        ) {
                            Support(pairing.step.summary, Modifier.weight(1f))
                            SmallButton("Computer", onPair, "Your computer and pairing")
                        }
                    }
                }
            }
        }
        PlacesBar(Place.MAKE, { if (it != Place.MAKE) onPlace(it) }, Modifier.align(Alignment.BottomCenter))
        // Kept while the panel fades, so that its words don't change on the way out.
        val asked = lastShown(projects?.find { it.key == removing })
        AnimatedVisibility(
            removing != null && asked != null,
            enter = fadeIn(Motion.move()),
            exit = fadeOut(Motion.move()),
        ) {
            val project = asked ?: return@AnimatedVisibility
            // The title says that a chat goes, so it never reads like the question that removes an app.
            BottomPanel("Remove this chat?", { removing = null }) {
                Column(Modifier.padding(top = Space.S.dp), Arrangement.spacedBy(Space.S.dp)) {
                    // Named, because the list behind it has several. One line of it, as in the list. Then what goes, and
                    // what doesn't. It can't be brought back, so the button has the color for deleting.
                    val named = "“${plainLine(project.title, REMOVED_TITLE)}”: its words and drawings go."
                    Text(if (project.installed != null) "$named The installed app stays." else named)
                    RemoveButton("Remove", {
                        removing = null
                        scope.launch {
                            try {
                                studio.store.remove(project.key)
                                gone += project.key
                                if (idea == project.key) idea = null
                                haptics.confirm()
                            } catch (_: IOException) {
                                haptics.reject()
                            }
                        }
                    })
                    QuietButton("Keep", { removing = null })
                }
            }
        }
    }
}

/** As much of a chat's title as fits the title of the panel in one line. */
private const val REMOVED_TITLE = 24

/** The one button here that deletes for good, in the same color as the platform's button for removing an app. */
@Composable
private fun RemoveButton(text: String, onClick: () -> Unit) = WideButton(
    text,
    onClick,
    Modifier,
    true,
    buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
)

/** The box for a new app. What is in it is kept, and goes nowhere without a tap on Send. */
@Composable
private fun IdeaBox(studio: Studio, key: String, onPair: () -> Unit, onOpen: (projectKey: String) -> Unit) {
    val connection = studio.connection(key) ?: return
    val (model, dictation) = chat(studio, connection, key)
    val project = model.project.collectAsStateWithLifecycle().value ?: return
    val conversation = remember(project) { Conversation(project) }
    val scripted = model.sync.scripted.collectAsStateWithLifecycle().value ?: model.isOnPhone
    val handed by studio.handed.collectAsStateWithLifecycle()
    // Taken from where they wait, so they are put in once, whoever else shows them.
    fun take() {
        studio.takeHanded()?.let { model.message.setTextAndPlaceCursorAtEnd(it) }
    }
    // Only an empty box takes them by itself. Words that someone is writing are never replaced.
    LaunchedEffect(handed) { if (handed != null && model.message.text.isBlank()) take() }
    Column(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
        handed?.takeIf { model.message.text.isNotBlank() }?.let { words ->
            Support("You also chose “$words”. Your own words are still here.")
            Row(horizontalArrangement = Arrangement.spacedBy(Space.S.dp)) {
                SmallButton("Use it", ::take)
                SmallButton("Keep mine", studio::forgetSuggestion)
            }
        }
        if (scripted) Support(DEMO_NOTE)
        Composer(
            model, dictation, conversation, project.draft.photos, scripted, onPair,
            hint = START_HINT, modifier = Modifier, tall = true, saysLink = false,
        ) {
            model.send {
                onOpen(key)
                // The chat follows the project from now on.
                model.rest()
            }
        }
    }
}

/** What can be done without a computer. It never looks as if an app could be made. */
@Composable
private fun NotConnected(
    studio: Studio,
    pairing: PairingState?,
    onPair: () -> Unit,
    onOpen: (projectKey: String) -> Unit,
) = Column(Modifier.fillMaxWidth().padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
    val handed by studio.handed.collectAsStateWithLifecycle()
    val starting = rememberCoroutineScope()
    if (pairing == null) {
        Support("This version can't connect to a computer, so it can't make real apps.")
    } else {
        // Only while it does wait. Once the demo has taken the idea, this is gone.
        handed?.let { Support("“$it” waits until your computer is connected.") }
        Support(
            if (pairing.hasToken) "Pair your computer again. Nothing you made or sent is lost."
            else "Your computer makes the apps. Connect it first.",
        )
        MainButton(if (pairing.hasToken) "Pair again" else "Connect your computer", onPair)
    }
    if (studio.demo != null) {
        QuietButton("Try the demo", onClick = {
            val key = ProjectStore.newKey(demo = true)
            // The idea that waited goes into the demo's message field, as words that were typed and not sent. From
            // this tap on it waits for nothing, so no later chat gets it too. Only a tap on Send sends it.
            val words = studio.takeHanded()
            if (words == null) onOpen(key) else starting.launch {
                try {
                    studio.store.update(key) { it.copy(draft = it.draft.copy(text = words)) }
                } catch (_: IOException) {
                    // It couldn't be kept, so it goes on waiting.
                    studio.handBack(words)
                }
                onOpen(key)
            }
        })
        Support("Shows how making an app works. Answers are prepared, with no AI.")
    }
}

@Composable
private fun Started(
    title: String,
    projects: List<Project>,
    studio: Studio,
    onOpen: (projectKey: String) -> Unit,
    onRemove: (projectKey: String) -> Unit,
) {
    if (projects.isEmpty()) return
    // The rows bring their own space above and below.
    Heading(title, Modifier.padding(top = Space.S.dp, bottom = Space.XS.dp), MaterialTheme.typography.titleSmall)
    for (project in projects) key(project.key) {
        val connection = studio.connection(project.key)
        val picture = remember(project) { project.newestPicture }
        StartedRow(
            project.title,
            if (project.scripted || ProjectStore.isDemo(project.key)) "Demo. ${project.status}" else project.status,
            { onOpen(project.key) },
            draft = !project.isFinished,
            onRemove = { onRemove(project.key) },
            art = if (picture == null || connection == null) null else (
                {
                    val pictures = remember(connection) { Pictures(studio.store, connection, project.key) }
                    Loaded(picture.fileId, null, Modifier.fillMaxSize(), ContentScale.Crop) {
                        pictures.drawn(picture, Pictures.SMALL)
                    }
                }
                ),
        )
    }
}

/** What the app looks like as far as anyone knows: the real one if there is one, or else the drawing. */
private val Project.newestPicture: Picture?
    get() = when (val last = events.lastOrNull { it is BuilderEvent.Draft || it is BuilderEvent.Preview }) {
        is BuilderEvent.Draft -> last.safe().screens.firstOrNull()?.picture
        is BuilderEvent.Preview -> last.pictures.firstOrNull()
        else -> null
    }

private val PairingStep.summary
    get() = when (this) {
        PairingStep.CHECKING -> "Checking your computer"
        PairingStep.NOT_FOUND -> "Can't find your computer. What you send waits here."
        PairingStep.SOMETHING_ELSE -> "Something else answers for your computer. Nothing is sent to it."
        else -> "Paired with your computer"
    }
