package dev.miniapp.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.reducedMotion
import dev.miniapp.design.rememberHaptics
import dev.miniapp.screens.ArrivingWords
import dev.miniapp.screens.Mine
import dev.miniapp.screens.Rows
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.SmallPicture
import dev.miniapp.screens.draftFrame
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.Preview
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.Step
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.launch

/**
 * Everything around one item of the chat.
 *
 * @property fresh true for words that just arrived.
 * @property startsRun true for the first of several items that the builder wrote one after the other.
 * @property enters true for an item that was not on the screen before, which comes in once.
 */
internal class Scene(
    val model: StudioModel,
    val project: Project,
    val conversation: Conversation,
    val install: InstallState,
    val look: Look,
    val fresh: Boolean,
    val startsRun: Boolean,
    val enters: Boolean = false,
)

@Composable
internal fun ChatItemView(item: ChatItem, scene: Scene) = Entrance(scene.enters) {
    when (item) {
        is ChatItem.FromPerson -> FromPerson(item, scene.model)
        is ChatItem.FromBuilder -> CompositionLocalProvider(LocalScene provides scene) { Event(item, scene) }
    }
}

private val LocalScene = staticCompositionLocalOf<Scene> { error("Only inside the chat") }

@Composable
private fun Event(item: ChatItem.FromBuilder, scene: Scene) = when (val event = item.event) {
    is BuilderEvent.Said -> FromBuilder(event) {
        Arriving(event.text)
        // An app that isn't ready yet, only to look at.
        if (event.photos.isNotEmpty()) Row(
            Modifier.horizontalScroll(rememberScrollState()),
            Arrangement.spacedBy(Space.S.dp),
        ) {
            for (picture in event.photos.take(4)) BuilderPicture(
                picture,
                scene.model,
                Modifier.height(UNPROVEN_PICTURE.dp),
            )
        }
    }
    is BuilderEvent.Ask -> Ask(event, item, scene.model)
    is BuilderEvent.Similar -> Similar(event, item, scene.model)
    is BuilderEvent.Notes -> Notes(event)
    is BuilderEvent.Draft -> Drawn(event, item, scene)
    is BuilderEvent.Proposal -> Proposal(event, item, scene)
    is BuilderEvent.Plan -> Plan(event)
    is BuilderEvent.Layouts -> Layouts(event, item, scene.model)
    is BuilderEvent.Question -> Question(event, item, scene.model)
    is Preview -> PreviewCard(event, item, scene.model)
    is BuilderEvent.Ready -> Ready(event, item, scene.model, scene.project, scene.install)
    is BuilderEvent.Stopped -> FromBuilder(event) {
        PlainText(event.text)
        event.stillWorks(scene.project.installed)?.let { PlainText(it) }
        event.nextStep(scene.conversation.canFinish)?.let { Support(it) }
    }
    is BuilderEvent.Progress, is BuilderEvent.Answered, is BuilderEvent.Unknown -> Unit
}

@Composable
private fun FromPerson(item: ChatItem.FromPerson, model: StudioModel) = Column(
    Modifier.fillMaxWidth(),
    Arrangement.spacedBy(Space.XS.dp),
    Alignment.End,
) {
    Mine {
        Column(Modifier.padding(horizontal = Space.L.dp, vertical = Space.M.dp), Arrangement.spacedBy(Space.S.dp)) {
            if (item.photos.isNotEmpty() || item.ownPhotos.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
                    val place = Modifier.width(96.dp).aspectRatio(1f).clip(SmallPicture)
                    for (photo in item.photos) Loaded(
                        photo.fileId,
                        "Your photo",
                        place,
                        ContentScale.Crop,
                        photo = true,
                    ) { model.pictures.sent(photo) }
                    for (name in item.ownPhotos) Loaded(name, "Your photo", place, ContentScale.Crop, photo = true) {
                        model.pictures.own(name)
                    }
                }
            }
            item.about?.let { Support(it) }
            PlainText(item.text)
        }
    }
}

/** What the person picked, as if they had said it. */
@Composable
private fun Picked(label: String) = Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
    Mine { PlainText(plainLine(label), Modifier.padding(horizontal = Space.L.dp, vertical = Space.M.dp)) }
}

/** Everything the builder says stands under its name, so it can't pass for the platform's own words. */
@Composable
private fun FromBuilder(event: BuilderEvent, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().widthIn(max = 560.dp),
    Arrangement.spacedBy(Space.M.dp),
) {
    val scene = LocalScene.current
    // Also after real AI has taken over a project that a stand-in began.
    if (scene.startsRun) Support(if (event.id <= scene.project.scriptedUpTo) "Demo" else "Your computer")
    content()
}

@Composable
private fun Arriving(text: String) = remember(text) { plain(text) }.let {
    ArrivingWords(it, LocalScene.current.fresh, Modifier.padding(end = Space.XL.dp))
}

@Composable
private fun Ask(event: BuilderEvent.Ask, item: ChatItem.FromBuilder, model: StudioModel) = FromBuilder(event) {
    val haptics = rememberHaptics()
    Arriving(event.question)
    if (item.open) FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.S.dp),
        verticalArrangement = Arrangement.spacedBy(Space.S.dp),
    ) {
        for (choice in event.choices.take(4)) SmallButton(plainLine(choice.label), {
            haptics.tick()
            model.choose(event, choice.id)
        })
    }
    // Without a pick, the person's own words follow.
    event.choices.find { it.id == item.chosen }?.let { Picked(it.label) }
}

/** Apps that exist already. Only one that is on this phone can be opened, and a button that can't work isn't shown. */
@Composable
private fun Similar(event: BuilderEvent.Similar, item: ChatItem.FromBuilder, model: StudioModel) = FromBuilder(event) {
    val apps = event.apps.take(2)
    val onPhone by produceState(emptySet<String>(), event.id, item.open) {
        if (item.open) value = model.onPhone(apps.map { it.appId })
    }
    val opening = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var problem by remember { mutableStateOf(false) }
    Rows(apps) { app ->
        val name = plainLine(app.name)
        PlainText(name, style = MaterialTheme.typography.titleMedium)
        PlainText(plainLine(app.about, 300))
        PlainText("Same: ${plainLine(app.same, 120)}")
        PlainText("Different: ${plainLine(app.different, 120)}")
        if (item.open && app.appId in onPhone) SmallButton(
            "Open it",
            { opening.launch { problem = !model.openOther(app.appId) } },
            "Open $name",
        )
    }
    if (problem) Support("It couldn't be opened. Try again.")
    if (item.open && event.choices.any { it.id == BuilderEvent.Similar.FRESH }) {
        QuietButton("Start fresh", {
            haptics.tick()
            model.choose(event, BuilderEvent.Similar.FRESH)
        })
    }
    if (item.chosen == BuilderEvent.Similar.FRESH) Picked("Start fresh")
}

@Composable
private fun Notes(event: BuilderEvent.Notes) = FromBuilder(event) {
    val notes = event.notes.take(5)
    // When every line is a guess, the mark stands once, beside the title.
    val all = notes.isNotEmpty() && notes.all { it.guess }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.S.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("What I know so far", Modifier.weight(1f))
        if (all) Support("guess")
    }
    Rows(notes) { note ->
        Row(horizontalArrangement = Arrangement.spacedBy(Space.S.dp), verticalAlignment = Alignment.CenterVertically) {
            PlainText(plainLine(note.title, 40), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (note.guess && !all) Support("guess")
        }
        PlainText(note.text)
    }
    // The marks say which lines are guesses. This only says what to do about one.
    if (notes.any { it.guess }) Support("Tell me if a guess is wrong.")
}

/** The drawing itself is at the top. This says what changed in it. */
@Composable
private fun Drawn(event: BuilderEvent.Draft, item: ChatItem.FromBuilder, scene: Scene) = FromBuilder(event) {
    val haptics = rememberHaptics()
    Arriving(event.description)
    val shown = scene.look.at(scene.conversation) ?: return@FromBuilder
    if (shown.draft.version != event.version) {
        val number = scene.conversation.drafts.indexOfFirst { it.version == event.version } + 1
        SmallButton("Show drawing $number", {
            haptics.tick()
            scene.look.version = event.version
            scene.look.part = null
        })
    } else if (item.newest && scene.conversation.canWrite && scene.conversation.open == null) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
            for (idea in event.ideas.map { plainLine(it, 120) }) SmallButton(idea, {
                haptics.tick()
                scene.model.ask(idea, shown.about(closer = false))
            })
        }
    }
}

/** The check before the build. Its two buttons are Studio's own words, whatever the builder calls its choices. */
@Composable
private fun Proposal(event: BuilderEvent.Proposal, item: ChatItem.FromBuilder, scene: Scene) = FromBuilder(event) {
    val number = scene.conversation.drafts.indexOfFirst { it.version == event.version } + 1
    if (!item.open) {
        Text(
            when (item.chosen) {
                // The app has versions. What the designer drew before it has numbers of its own.
                BuilderEvent.Proposal.BUILD ->
                    if (number > 0) "Building from drawing $number." else "You chose to build it."
                BuilderEvent.Proposal.NOT_YET -> "You wanted to change more before building."
                else -> "This check is closed. Nothing was built from it."
            },
        )
        return@FromBuilder
    }
    Heading("Shall I build it?", style = MaterialTheme.typography.headlineLarge)
    val built = if (event.changes.isEmpty()) "Nothing is built yet." else "This change isn't built yet."
    Support(if (number > 0) "Drawing $number. $built" else built)
    PlainText(plainLine(event.name), style = MaterialTheme.typography.titleMedium)
    PlainText(event.summary)
    PlainList("What changes in your app", event.changes)
    PlainList("What it will do", event.statements)
    PlainList("What I guessed", event.guesses)
    if (event.changes.isNotEmpty()) Text("Your app stays as it is until you update it.")
    // The demo makes the same app every time. Once that is on the phone, this says so before the build and not after
    // it. Only the demo has to ask the platform, and its buttons come with the answer, so none changes under a finger.
    val asks = remember(event.id) { demoVersion(scene.project, event, scene.model.isOnPhone) != null }
    var known by remember(event.id) { mutableStateOf(!asks) }
    var there by remember(event.id) { mutableStateOf<InstalledApp?>(null) }
    LaunchedEffect(event.id) {
        if (asks) there = scene.model.builtAlready(event)
        known = true
    }
    if (!known) return@FromBuilder
    there?.let { app ->
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(Space.M.dp)) {
            Text("${app.name} is already on this phone. Building it again changes nothing.")
            if (scene.install is InstallState.Failed) Text(scene.install.message)
        }
        MainButton("Open ${app.name}", { scene.model.openThere(app) })
        if (event.choices.any { it.id == BuilderEvent.Proposal.BUILD }) {
            QuietButton("Build anyway", { scene.model.choose(event, BuilderEvent.Proposal.BUILD) })
        }
        return@FromBuilder
    }
    if (event.choices.any { it.id == BuilderEvent.Proposal.BUILD }) {
        MainButton("Build it", { scene.model.choose(event, BuilderEvent.Proposal.BUILD) })
    }
    if (event.choices.any { it.id == BuilderEvent.Proposal.NOT_YET }) {
        QuietButton("Not yet", { scene.model.choose(event, BuilderEvent.Proposal.NOT_YET) })
    }
}

@Composable
private fun Plan(plan: BuilderEvent.Plan) = FromBuilder(plan) {
    Arriving(plan.summary)
    PlainList("What it assumed", plan.assumptions)
    PlainList("How to tell it works", plan.statements)
}

@Composable
private fun Layouts(event: BuilderEvent.Layouts, item: ChatItem.FromBuilder, model: StudioModel) = FromBuilder(event) {
    val designing = event.step == Step.DESIGNING
    val layouts = event.layouts.filter { layout -> event.choices.any { it.id == layout.choice } }
    if (!item.open || layouts.isEmpty()) {
        val name = layouts.find { it.choice == item.chosen }?.name
        val what = if (designing) "idea" else "layout"
        Text(
            if (name == null) "These ${what}s were not used."
            else "You picked ${if (designing) "an" else "a"} $what: ${plainLine(name)}",
        )
        return@FromBuilder
    }
    val haptics = rememberHaptics()
    var picked by rememberSaveable(event.id) { mutableStateOf(layouts.first().choice) }
    Heading(if (designing) "Which one is closest?" else "Pick a layout")
    Support(if (designing) "Rough ideas. You can change everything." else "Rough drafts. Nothing is built yet.")
    Row(
        Modifier.horizontalScroll(rememberScrollState()).selectableGroup().padding(12.dp),
        Arrangement.spacedBy(28.dp),
    ) {
        for (layout in layouts) {
            val selected = layout.choice == picked
            Column(
                Modifier.width(148.dp)
                    .selectable(selected, role = Role.RadioButton) {
                        if (!selected) haptics.tick()
                        picked = layout.choice
                    },
                Arrangement.spacedBy(16.dp),
            ) {
                BuilderPicture(layout.picture, model, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected, onClick = null)
                    PlainText(
                        plainLine(layout.name),
                        Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
    }
    layouts.find { it.choice == picked }?.let { layout ->
        PlainText(layout.description, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    MainButton(if (designing) "Start with this" else "Use this layout", onClick = { model.choose(event, picked) })
}

@Composable
private fun Question(event: BuilderEvent.Question, item: ChatItem.FromBuilder, model: StudioModel) =
    FromBuilder(event) {
        PlainText(event.problem, style = MaterialTheme.typography.titleMedium)
        if (!item.open) {
            val label = event.choices.find { it.id == item.chosen }?.label
            Text(if (label == null) "You didn't pick an answer." else "You picked: ${plainLine(label)}")
            return@FromBuilder
        }
        event.stillWorks?.let { PlainText(it) }
        PlainText(event.question)
        val haptics = rememberHaptics()
        var picked by rememberSaveable(event.id) { mutableStateOf<String?>(null) }
        Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
            for (choice in event.choices.take(3)) {
                val selected = choice.id == picked
                val colors = MaterialTheme.colorScheme
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clip(SmallPicture).background(colors.surfaceContainer)
                        .selectable(selected, role = Role.RadioButton) {
                            if (!selected) haptics.tick()
                            picked = choice.id
                        }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected, onClick = null)
                    PlainText(plainLine(choice.label), Modifier.padding(start = 12.dp))
                }
            }
        }
        MainButton("Do this", onClick = { picked?.let { model.choose(event, it) } }, enabled = picked != null)
    }

@Composable
private fun PreviewCard(event: Preview, item: ChatItem.FromBuilder, model: StudioModel) = FromBuilder(event) {
    // A stand-in on the phone is not the person's computer, and nothing here may say that it is.
    val wrote = if (event.id <= LocalScene.current.project.scriptedUpTo) "The demo" else "Your computer"
    PlainText(plainLine(event.name), style = MaterialTheme.typography.titleLarge)
    if (!item.open) {
        Text(
            when (item.chosen) {
                Preview.APPROVE -> "You approved version ${event.version}."
                Preview.DISCARD -> "You discarded version ${event.version}."
                else -> "Version ${event.version} was not used."
            },
        )
        return@FromBuilder
    }
    if (item.signingFailed) {
        Text("$wrote couldn't sign the app. Nothing was installed. Approve it again.")
    }
    Support("Version ${event.version}. Built and checked. Not installed yet.")
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
        Arrangement.spacedBy(28.dp),
    ) { for (picture in event.pictures) BuilderPicture(picture, model, Modifier.width(196.dp)) }
    // What it keeps and what the assistant could do are the platform's to say, in its own words, right after Approve.
    // That it reaches out of the phone is said here too, so that nobody learns it only at the install question.
    PlainList("What it would use, if you allow it", event.uses)
    if (event.resetsAccess) Text("Installing it turns off the assistant's access, because the app changed.")
    Support("Next, MiniApps shows what it keeps and what it may do.")
    if (event.choices.any { it.id == Preview.APPROVE }) {
        MainButton("Approve", onClick = { model.choose(event, Preview.APPROVE) })
    }
    if (event.choices.any { it.id == Preview.DISCARD }) {
        QuietButton("Discard", onClick = { model.choose(event, Preview.DISCARD) })
    }
}

/**
 * The app that was made. Until it is installed, this is a quiet card with the one tap that hands it to the platform,
 * which checks it and asks the person on its own screen. Once it is on the phone, this is where the chat was going.
 */
@Composable
private fun Ready(
    event: BuilderEvent.Ready,
    item: ChatItem.FromBuilder,
    model: StudioModel,
    project: Project,
    install: InstallState,
) {
    val installed = project.installed
    if (!item.newest) {
        Support("Version ${event.version} was made.")
        return
    }
    // Only an install that the person just watched arrives. Coming back to it, or scrolling to it, shows it as it is.
    var arrived by rememberSaveable { mutableStateOf(false) }
    if (installed != null && installed.version >= event.version) {
        ArrivedPanel(
            arrives = install is InstallState.Done && !arrived,
            onArrives = { arrived = true },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            // The newest look that the builder showed of this version. It is real now, so it has no frame of a draft.
            project.events.filterIsInstance<Preview>().lastOrNull { it.id < event.id && it.version == event.version }
                ?.pictures?.firstOrNull()?.let { picture ->
                    val ratio = (picture.width.toFloat() / picture.height.coerceAtLeast(1)).coerceIn(0.4f, 2.5f)
                    Loaded(
                        picture.fileId,
                        "Picture: ${plainLine(picture.description, 300)}",
                        Modifier.height(if (ratio > 1f) 120.dp else 168.dp).aspectRatio(ratio).clip(SmallPicture)
                            .then(
                                if (isSystemInDarkTheme()) Modifier.border(
                                    1.dp,
                                    LocalPlatformColors.current.line,
                                    SmallPicture,
                                ) else Modifier,
                            ),
                        // The check before the install showed it, so the card is whole when it turns into this one.
                        have = remember(picture) { model.pictures.kept(picture) },
                    ) { model.pictures.drawn(picture) }
                }
            Heading("It's ready")
            Support("Version ${installed.version} is on this phone.")
            if ((install as? InstallState.Done)?.accessTurnedOff == true) {
                Text("The app changed, so the assistant's access is off. You can turn it on again.")
            }
            if (install is InstallState.Failed) Text(install.message)
            MainButton("Open ${installed.name}", onClick = { model.openApp() })
        }
        return
    }
    // Also for someone who comes back to the chat later. What the platform said then is kept with it.
    val there = (install as? InstallState.AlreadyThere)?.app ?: project.alreadyThere(event)
    if (there != null) {
        SpacedPanel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Heading(there.name)
            Text(
                if (there.version > event.version) "A newer version is already on this phone."
                else "Already on this phone.",
            )
            if (install is InstallState.Failed) Text(install.message)
            MainButton("Open ${there.name}", onClick = { model.openThere(there) })
        }
        return
    }
    SpacedPanel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Heading("Ready to install")
        if (event.id <= project.scriptedUpTo) Text("A prepared demo app, not made from your words.")
        Text("MiniApps checks it, then asks you.")
        when (install) {
            is InstallState.Failed -> Text(install.message)
            is InstallState.Replaces -> Text(
                "${install.app.name}, version ${install.app.version}, is on this phone and didn't come " +
                    "from this chat. Installing replaces it.",
            )
            else -> Unit
        }
        MainButton(
            when (install) {
                is InstallState.Fetching -> "Getting it…"
                is InstallState.Asking -> "Waiting for you…"
                is InstallState.Replaces -> "Replace"
                else -> "Install"
            },
            onClick = { model.install(event, replace = install is InstallState.Replaces) },
            enabled = install !is InstallState.Fetching && install !is InstallState.Asking,
        )
    }
}

/**
 * A picture from the builder. It always has the frame of a draft and does nothing when tapped, so a picture of
 * a platform screen can't be used as one.
 */
@Composable
private fun BuilderPicture(picture: Picture, model: StudioModel, modifier: Modifier) {
    val ratio = (picture.width.toFloat() / picture.height.coerceAtLeast(1)).coerceIn(0.4f, 2.5f)
    Loaded(
        picture.fileId,
        "Picture: ${plainLine(picture.description, 300)}",
        modifier.aspectRatio(ratio).draftFrame(),
    ) { model.pictures.drawn(picture) }
}

/**
 * What was loaded for [id]: null while loading, and empty when there is nothing to show.
 *
 * @param again loads once more when it changes and there is nothing to show yet.
 * @param have what is known already, which is there from the first frame.
 */
@Composable
internal fun <T : Any> loaded(id: String, again: Any?, have: T? = null, load: suspend () -> T?): Result<T?>? =
    // Begins anew for another picture. What is remembered would otherwise belong to the place on the screen, and the
    // drawing of one version would stay there for the next.
    key(id) {
        val result by produceState(have?.let { Result.success<T?>(it) }, again) {
            if (value?.getOrNull() == null) value = Result.success(load())
        }
        result
    }

/**
 * @param description null where the picture stands inside something that already says what it is.
 * @param photo true for the person's own photo, which is shown as it is in light and dark.
 * @param have the picture, where it is at hand already. It is then drawn in the first frame, with what is around it.
 */
@Composable
internal fun Loaded(
    id: String,
    description: String?,
    modifier: Modifier,
    scale: ContentScale = ContentScale.Fit,
    again: Any? = null,
    photo: Boolean = false,
    have: ImageBitmap? = null,
    load: suspend () -> ImageBitmap?,
) {
    val result = loaded(id, again, have, load)
    val image = result?.getOrNull()
    val still = reducedMotion()
    // A drawing is mostly white paper. In the dark it is turned down a little, so that it doesn't glare. Its colors stay.
    val dimmed = if (!photo && isSystemInDarkTheme()) ColorFilter.tint(
        Color.Black.copy(alpha = DARK_SCRIM),
        BlendMode.SrcAtop,
    ) else null
    // Its place is there from the start. A picture that is there at once came with what is around it, and one that
    // took a while fades in.
    val shown = key(id) {
        val began = remember { TimeSource.Monotonic.markNow() }
        val shown = remember { Animatable(if (image != null) 1f else 0f) }
        LaunchedEffect(image != null) {
            if (image == null) return@LaunchedEffect
            if (still || began.elapsedNow() < AT_ONCE) shown.snapTo(1f) else shown.animateTo(1f, Motion.move())
        }
        shown
    }
    Box(modifier, Alignment.Center) {
        when {
            // What is cut off is at the bottom, because an app says at the top what it is.
            image != null -> Image(
                image,
                description,
                Modifier.fillMaxSize().graphicsLayer { alpha = shown.value },
                if (scale == ContentScale.Crop) Alignment.TopCenter else Alignment.Center,
                scale,
                colorFilter = dimmed,
            )
            result != null && description != null -> Support(
                "$description. It couldn't be loaded.",
                Modifier.padding(8.dp),
            )
        }
    }
}

/** How much black lies over a drawing in the dark. */
private const val DARK_SCRIM = 0.11f
private const val UNPROVEN_PICTURE = 240

/** A picture that is kept on the phone is there within this time. */
private val AT_ONCE = 80.milliseconds
