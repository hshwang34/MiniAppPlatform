package dev.miniapp.studio

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Support
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.Preview
import dev.miniapp.studio.connection.Picture

@Composable
internal fun ChatItemView(
    item: ChatItem,
    model: StudioModel,
    project: Project,
    install: InstallState,
) = when (item) {
    is ChatItem.FromPerson -> FromPerson(item, model)
    is ChatItem.FromBuilder -> CompositionLocalProvider(
        LocalStandIn provides (item.event.id <= project.scriptedUpTo),
    ) { Event(item, model, project, install) }
}

/** True for what a stand-in wrote, also after real AI has taken over the project. */
private val LocalStandIn = compositionLocalOf { false }

@Composable
private fun Event(
    item: ChatItem.FromBuilder,
    model: StudioModel,
    project: Project,
    install: InstallState,
) = when (val event = item.event) {
    is BuilderEvent.Said -> FromBuilder { PlainText(event.text) }
    is BuilderEvent.Plan -> Plan(event)
    is BuilderEvent.Layouts -> Layouts(event, item, model)
    is BuilderEvent.Question -> Question(event, item, model)
    is Preview -> PreviewCard(event, item, model)
    is BuilderEvent.Ready -> Ready(event, item, model, project, install)
    is BuilderEvent.Stopped -> FromBuilder {
        PlainText(event.text)
        event.stillWorks?.let { PlainText(it) }
        Support("Write a message to go on.")
    }
    is BuilderEvent.Progress, is BuilderEvent.Answered, is BuilderEvent.Unknown -> Unit
}

@Composable
private fun FromPerson(item: ChatItem.FromPerson, model: StudioModel) = Column(
    Modifier.fillMaxWidth().padding(start = 40.dp),
    Arrangement.spacedBy(4.dp),
    Alignment.End,
) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            if (item.photos.isNotEmpty() || item.ownPhotos.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    for (photo in item.photos) Loaded(photo.fileId, "Your photo", Modifier.width(96.dp).aspectRatio(1f)) {
                        model.picture(photo)
                    }
                    for (name in item.ownPhotos) Loaded(name, "Your photo", Modifier.width(96.dp).aspectRatio(1f)) {
                        model.ownPhoto(name)
                    }
                }
            }
            PlainText(item.text)
        }
    }
    if (item.sending) Support("Sending")
}

/** Everything the builder says stands under its name, so it can't pass for the platform's own words. */
@Composable
private fun FromBuilder(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().widthIn(max = 560.dp),
    Arrangement.spacedBy(12.dp),
) {
    Support(if (LocalStandIn.current) "Practice builder" else "Builder")
    content()
}

@Composable
private fun Plan(plan: BuilderEvent.Plan) = FromBuilder {
    PlainText(plan.summary)
    PlainList("What it assumed", plan.assumptions)
    PlainList("How you can tell that it works", plan.statements)
}

@Composable
private fun Layouts(event: BuilderEvent.Layouts, item: ChatItem.FromBuilder, model: StudioModel) = FromBuilder {
    if (!item.open) {
        val name = event.layouts.find { it.choice == item.chosen }?.name
        Text(if (name == null) "These layouts were not used." else "You picked a layout: ${plainLine(name)}")
        return@FromBuilder
    }
    var picked by rememberSaveable(event.id) { mutableStateOf(event.layouts.first().choice) }
    Heading("Pick a layout")
    Support("Rough drafts. Nothing is built yet.")
    Row(
        Modifier.horizontalScroll(rememberScrollState()).selectableGroup().padding(12.dp),
        Arrangement.spacedBy(28.dp),
    ) {
        for (layout in event.layouts) {
            val selected = layout.choice == picked
            Column(
                Modifier.width(148.dp)
                    .selectable(selected, role = Role.RadioButton) { picked = layout.choice },
                Arrangement.spacedBy(16.dp),
            ) {
                BuilderPicture(layout.picture, model, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected, onClick = null)
                    PlainText(
                        plainLine(layout.name), Modifier.padding(start = 8.dp),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
    }
    event.layouts.find { it.choice == picked }?.let { layout ->
        PlainText(layout.description, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    MainButton("Use this layout", onClick = { model.choose(event, picked) })
}

@Composable
private fun Question(event: BuilderEvent.Question, item: ChatItem.FromBuilder, model: StudioModel) = FromBuilder {
    PlainText(event.problem, style = MaterialTheme.typography.titleLarge)
    if (!item.open) {
        val label = event.choices.find { it.id == item.chosen }?.label
        Text(if (label == null) "You didn't pick an answer." else "You picked: ${plainLine(label)}")
        return@FromBuilder
    }
    event.stillWorks?.let { PlainText(it) }
    PlainText(event.question)
    var picked by rememberSaveable(event.id) { mutableStateOf<String?>(null) }
    Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
        for (choice in event.choices.take(3)) {
            val selected = choice.id == picked
            val colors = MaterialTheme.colorScheme
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .border(
                        if (selected) 2.dp else 1.dp, if (selected) colors.onSurface else colors.outline,
                        MaterialTheme.shapes.medium,
                    )
                    .selectable(selected, role = Role.RadioButton) { picked = choice.id }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected, onClick = null)
                PlainText(plainLine(choice.label), Modifier.padding(start = 12.dp))
            }
        }
    }
    MainButton("Do it this way", onClick = { picked?.let { model.choose(event, it) } }, enabled = picked != null)
}

@Composable
private fun PreviewCard(event: Preview, item: ChatItem.FromBuilder, model: StudioModel) = FromBuilder {
    val haptics = LocalHapticFeedback.current
    PlainText(plainLine(event.name), style = MaterialTheme.typography.titleLarge)
    if (!item.open) {
        Text(
            when (item.chosen) {
                Preview.APPROVE -> "You approved draft ${event.version}."
                Preview.DISCARD -> "You didn't keep draft ${event.version}."
                else -> "Draft ${event.version} was not used."
            },
        )
        return@FromBuilder
    }
    if (item.signingFailed) {
        Text("This draft couldn't be signed on the computer, so nothing was installed. You can approve it again.")
    }
    Support("Draft ${event.version}. It is not installed.")
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(12.dp),
        Arrangement.spacedBy(28.dp),
    ) { for (picture in event.pictures) BuilderPicture(picture, model, Modifier.width(196.dp)) }
    PlainList(
        "What it would keep on this phone",
        event.stores.map { if (it.fields.isEmpty()) it.title else "${it.title}: ${it.fields.joinToString()}" },
    )
    PlainList(
        "What the assistant could do, if you allow it",
        event.tools.map { "${it.title}. ${if (it.changes) "You approve each change." else "Only reads."}" },
    )
    if (event.resetsAccess) Text("Installing it would turn off the assistant's access, because the app changed.")
    Support("This is the builder's description. Before anything is installed, the platform checks the app itself.")
    if (event.choices.any { it.id == Preview.APPROVE }) {
        MainButton("Approve this draft", onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            model.choose(event, Preview.APPROVE)
        })
    }
    if (event.choices.any { it.id == Preview.DISCARD }) {
        QuietButton("Don't keep it", onClick = { model.choose(event, Preview.DISCARD) })
    }
    Support("Or write what to change.")
}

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
    SpacedPanel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        if (installed != null && installed.version >= event.version) {
            Heading("It's ready")
            Text("${installed.name}, version ${installed.version}, is on this phone.")
            if ((install as? InstallState.Done)?.accessTurnedOff == true) {
                Text("The assistant's access was turned off, because the app changed. You can turn it on again.")
            }
            if (install is InstallState.Failed) Text(install.message)
            QuietButton("Open ${installed.name}", onClick = { model.openApp() })
            Support("To change it, write what you want below.")
            return@SpacedPanel
        }
        Heading("Your app is made")
        if (event.id <= project.scriptedUpTo) Text("It is a prepared practice app. It wasn't made from your words.")
        Text("Nothing is installed yet. The platform checks it first, then asks you.")
        when (install) {
            is InstallState.Failed -> Text(install.message)
            is InstallState.Replaces -> Text(
                "${install.app.name}, version ${install.app.version}, is already on this phone and wasn't installed " +
                    "from this conversation. This would replace it.",
            )
            else -> Unit
        }
        MainButton(
            when (install) {
                is InstallState.Fetching -> "Fetching…"
                is InstallState.Asking -> "Waiting for your answer…"
                is InstallState.Replaces -> "Replace it"
                else -> "Check and install"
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
        picture.fileId, "Picture from the builder: ${plainLine(picture.description, 300)}",
        modifier.aspectRatio(ratio).draftFrame(),
    ) { model.picture(picture) }
}

@Composable
internal fun Loaded(key: String, description: String, modifier: Modifier, load: suspend () -> ImageBitmap?) {
    // Null while loading, and empty when there is nothing to show.
    val result by produceState<Result<ImageBitmap?>?>(null, key) { value = Result.success(load()) }
    Box(modifier, Alignment.Center) {
        val image = result?.getOrNull()
        when {
            image != null -> Image(image, description, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            result != null -> Support("$description. It couldn't be loaded.", Modifier.padding(8.dp))
        }
    }
}
