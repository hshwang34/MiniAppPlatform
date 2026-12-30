package dev.miniapp.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.miniapp.design.Haptics
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.Space

@Composable
internal fun Tile(
    tile: HomeTile,
    place: Int,
    modifier: Modifier,
    largeText: Boolean,
    show: Boolean,
    selected: Boolean?,
    actions: HomeActions,
    changes: List<Pair<String, () -> Unit>>,
    /** True for an app that was just installed. It lands once. */
    arrives: Boolean = false,
    haptics: Haptics? = null,
    pictureArea: (IntSize) -> Unit = {},
    widget: @Composable () -> Unit,
) {
    val draft = tile.status == TileStatus.DRAFT
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(show, selected, tile.wide, place) { if (show || selected == true) view.bringIntoView() }
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    // It follows the finger, and turns back at once if the finger leaves.
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, Motion.tap(), label = "press")
    val landing = landing(arrives, haptics)
    val hold = {
        haptics?.lift()
        actions.arrange(tile.id)
    }
    val press = Modifier.combinedClickable(
        interactionSource = touch,
        indication = null,
        role = Role.Button,
        onClickLabel = if (selected == null) "Open" else "Select",
        onLongClickLabel = if (selected == null) "Arrange" else null,
        onLongClick = if (selected == null) hold else null,
        // The tile gives its own, so that picking one up always feels the same.
        hapticFeedbackEnabled = haptics == null,
        onClick = {
            if (selected == null) actions.open(tile.id)
            else {
                if (selected == false) haptics?.tick()
                actions.select(tile.id)
            }
        },
    ).semantics {
        customActions = changes.map { (label, change) ->
            CustomAccessibilityAction(label) {
                change()
                true
            }
        }
        if (selected != null) this.selected = selected
    }
    Column(
        modifier.bringIntoViewRequester(view)
            .graphicsLayer {
                val size = scale * (0.86f + 0.14f * landing.value)
                scaleX = size
                scaleY = size
                alpha = landing.value.coerceIn(0f, 1f)
            }
            .then(press),
    ) {
        TilePicture(tile, largeText, selected, pictureArea, widget) {
            TileButtons(tile, hold) {
                haptics?.tick()
                actions.press(tile.id, it)
            }
        }
        val status = when (tile.status) {
            TileStatus.STARTING -> "Starting…"
            TileStatus.UPDATING -> "Updating…"
            TileStatus.CHANGED -> "Just changed"
            else -> null
        }
        // Said large above already. It keeps its room, so nothing moves when a picture arrives, and a screen reader
        // still hears it with the name.
        TileWords(tile.name, status ?: tile.line, draft, hidden = status == null && tile.lineAbove)
    }
}

/** From 0 to 1 while an app that was just installed lands in its place, and 1 for every other. */
@Composable
private fun landing(arrives: Boolean, haptics: Haptics?): Animatable<Float, *> {
    // Saved, so that turning the phone doesn't let it land again.
    var landed by rememberSaveable { mutableStateOf(false) }
    val landing = remember { Animatable(if (arrives && !landed) 0f else 1f) }
    LaunchedEffect(arrives) {
        if (!arrives || landed) return@LaunchedEffect
        landed = true
        haptics?.confirm()
        landing.snapTo(0f)
        landing.animateTo(1f, Motion.lively())
    }
    return landing
}

/** The picture is the tile. There is no card around it, and its words stand below it on the board. */
@Composable
private fun TilePicture(
    tile: HomeTile,
    largeText: Boolean,
    selected: Boolean?,
    onArea: (IntSize) -> Unit,
    widget: @Composable () -> Unit,
    buttons: @Composable () -> Unit,
) {
    val colors = LocalPlatformColors.current
    val shape = MaterialTheme.shapes.large
    val edge = when {
        selected == true -> 3.dp
        tile.status == TileStatus.CHANGED -> 2.5.dp
        else -> null
    }
    Box(
        Modifier.fillMaxWidth().height(pictureHeight(tile.wide, largeText))
            .then(
                if (tile.status == TileStatus.DRAFT) Modifier.draftFrame()
                else Modifier.clip(shape).background(colors.sheet),
            )
            .then(if (edge != null) Modifier.border(edge, colors.ink, shape) else Modifier)
            .onSizeChanged(onArea),
    ) {
        when (tile.status) {
            TileStatus.STARTING -> Unit
            TileStatus.STOPPED -> Text(
                "Tap to open and see the latest.",
                Modifier.align(Alignment.CenterStart).padding(Space.M.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            // An old picture never looks current.
            TileStatus.UPDATING -> Box(Modifier.fillMaxSize().alpha(0.3f)) { widget() }
            else -> {
                widget()
                if (selected == null && tile.status == TileStatus.READY) buttons()
            }
        }
    }
}

private fun pictureHeight(wide: Boolean, largeText: Boolean) = if (largeText) 186.dp else if (wide) 176.dp else 136.dp

/** The name of a tile and one line about it, on the board itself. */
@Composable
private fun TileWords(name: String, line: String, draft: Boolean, hidden: Boolean = false) =
    Column(Modifier.fillMaxWidth().padding(start = 2.dp, top = 7.dp, end = 2.dp)) {
        val colors = LocalPlatformColors.current
        Text(
            name,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, lineHeight = 19.sp),
            color = if (draft) colors.draftText else colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            line,
            if (hidden) Modifier.drawWithContent { } else Modifier,
            style = MaterialTheme.typography.bodySmall,
            color = if (draft) colors.draftText else colors.inkSoft,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }

/** An app that is still being made. It is blue, drawn in lines that run past its corners, and leads to its chat. */
@Composable
internal fun DraftTile(tile: HomeTile, modifier: Modifier, largeText: Boolean, onOpen: () -> Unit) =
    Column(modifier.tappable(onClick = onOpen)) {
        val colors = LocalPlatformColors.current
        Box(Modifier.fillMaxWidth().height(pictureHeight(tile.wide, largeText)).draftFrame()) {
            Icon(
                painterResource(R.drawable.sketch_plant),
                null,
                Modifier.align(Alignment.Center).padding(Space.L.dp).fillMaxHeight().aspectRatio(1f),
                tint = colors.draftText,
            )
            Text(
                "Draft",
                Modifier.align(Alignment.BottomEnd).padding(horizontal = Space.S.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = colors.draftText,
            )
        }
        TileWords(tile.name, tile.line, draft = true)
    }

/**
 * See-through buttons over the ones in the picture. The tile around them still opens the app, and holding a button is
 * holding the tile, so it never saves anything.
 */
@Composable
private fun TileButtons(tile: HomeTile, onHold: () -> Unit, onPress: (String) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxSize()) {
        for (button in tile.buttons) {
            val wide = maxWidth * button.width
            val high = maxHeight * button.height
            val busy = tile.pressed == button.name
            Box(
                Modifier.offset(maxWidth * button.left, maxHeight * button.top).size(wide, high)
                    .clip(RoundedCornerShape(minOf(wide, high) / 2 * button.round))
                    .background(if (busy) Color.Gray.copy(alpha = 0.35f) else Color.Transparent)
                    .combinedClickable(
                        enabled = tile.pressed == null,
                        role = Role.Button,
                        hapticFeedbackEnabled = false,
                        onLongClickLabel = "Arrange",
                        onLongClick = onHold,
                    ) { onPress(button.name) }
                    .semantics { contentDescription = button.label },
            )
        }
    }
