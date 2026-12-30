package dev.miniapp.studio

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.Motion
import dev.miniapp.design.Space
import dev.miniapp.design.previousValue
import dev.miniapp.design.reducedMotion
import dev.miniapp.studio.connection.BuilderEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withTimeoutOrNull

/** The talk. It shows what is new by itself, unless a finger is on it. */
@Composable
internal fun Thread(
    model: StudioModel,
    project: Project,
    conversation: Conversation,
    install: InstallState,
    look: Look,
    modifier: Modifier,
) {
    val list = rememberLazyListState()
    val count = conversation.items.size + if (project.gone) 1 else 0
    ShowsWhatIsNew(list, conversation, install, count)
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
        itemsIndexed(
            conversation.items,
            key = { _, item -> if (item is ChatItem.FromBuilder && item.open) "${item.id}-open" else item.id },
        ) { i, item ->
            // The person's own words come in when they are sent, and not again when the builder confirms them.
            val enters = arrivals.isNew(item.id) && (item !is ChatItem.FromPerson || item.sending)
            val scene = Scene(
                model,
                project,
                conversation,
                install,
                look,
                fresh = item is ChatItem.FromBuilder && item.event.id > read,
                startsRun = conversation.items.getOrNull(i - 1) !is ChatItem.FromBuilder,
                enters = enters,
            )
            Box(if (still) Modifier else moving(item, enters)) { ChatItemView(item, scene) }
        }
        if (project.gone) item("gone") { Gone(isInstalled = project.installed != null) }
        // Scrolling here shows the end of the last card, however tall it is.
        if (count > 0) item("end") { Spacer(Modifier.height(1.dp)) }
    }
}

/**
 * What leaves fades, and what stays glides to its new place. A new item has its own way in. The person's words never
 * fade: once the builder has them they are another item with the same look, and must not blink.
 */
private fun LazyItemScope.moving(item: ChatItem, enters: Boolean): Modifier {
    val fades = item !is ChatItem.FromPerson
    return Modifier.animateItem(
        fadeInSpec = if (fades && !enters) Motion.move<Float>() else null,
        placementSpec = Motion.settle(IntOffset.VisibilityThreshold),
        fadeOutSpec = if (fades) Motion.move<Float>() else null,
    )
}

@Composable
private fun Gone(isInstalled: Boolean) = SpacedPanel {
    Text("Your computer no longer has this app, so it can't be changed here.")
    Text(
        if (isInstalled) "The installed app still works. To change it, start a new app."
        else "Start a new app to go on. You can copy your words from here.",
    )
}

/** @param count how many items the talk has. The place after them is its end. */
@Composable
private fun ShowsWhatIsNew(list: LazyListState, conversation: Conversation, install: InstallState, count: Int) {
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
                    snapshotFlow { list.layoutInfo.viewportSize }.drop(1)
                        .collectLatest { list.animateScrollToItem(to) }
                }
            }
        }
    }
    LaunchedEffect(list) { list.keepEndInView { finger } }
    // A card at the end that changes its height, as one does that closes after a choice or turns into the installed
    // app, has no new item for the scroll above to go to. A talk that rested at its end is measured from its end again,
    // in the same frame, so the card never stands cut off or leaves older words in its place for a moment. That is why
    // this is asked for here and not in an effect.
    val now = Told(count, conversation, install)
    val before = previousValue(now)
    if (opened && count > 0 && count == before.count && now != before && !finger &&
        Snapshot.withoutReadObservation { !list.canScrollForward && !list.isScrollInProgress }
    ) list.requestScrollToItem(count)
}

/** What the talk shows. A [Conversation] is made anew with every change, and only equals itself. */
private data class Told(val count: Int, val conversation: Conversation, val install: InstallState)

/**
 * The room for the talk changes after the words have arrived: the drawings above unfold with a spring, the keyboard
 * comes, a line about the work appears. A talk that rested at its end keeps its end in view, by as much as the room
 * shrank. This is no scroll of its own, so it never stops one that is under way.
 *
 * @param finger whether the person is moving the talk now.
 */
private suspend fun LazyListState.keepEndInView(finger: () -> Boolean) {
    var height = -1
    var items = 0
    var atEnd = false
    snapshotFlow { Triple(layoutInfo.viewportSize.height, canScrollForward, layoutInfo.totalItemsCount) }
        .collect { (now, more, total) ->
            if (atEnd && now < height && !finger()) dispatchRawDelta((height - now).toFloat())
            // While the room goes on shrinking, the talk is one frame behind its end and still belongs there. A new
            // item is another matter: it is shown from its top, by the scroll for it.
            atEnd = !more || atEnd && now != height && total == items
            height = now
            items = total
        }
}

/** Longer than the keyboard takes to leave, in milliseconds. */
private const val KEYBOARD_LEAVES = 1_000L

/** The talk fades out at its top and bottom edge, so that a line is never cut in half under what stays in place. */
private fun Modifier.softEdges(ground: Color) = drawWithContent {
    drawContent()
    val edge = SOFT_EDGE.dp.toPx()
    drawRect(Brush.verticalGradient(listOf(ground, Color.Transparent), 0f, edge), size = Size(size.width, edge))
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, ground), size.height - edge, size.height),
        Offset(0f, size.height - edge),
        Size(size.width, edge),
    )
}

/** Less than the space around the talk, so nothing is faint while it rests at either end. */
private const val SOFT_EDGE = 12
