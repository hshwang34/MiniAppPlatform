package dev.miniapp.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.pressed
import dev.miniapp.design.rememberHaptics
import kotlinx.coroutines.launch

/** The four main places. */
enum class Place(val title: String) { HOME("Home"), DISCOVER("Playground"), MAKE("Make"), YOU("You") }

/** Settings stands behind You. The online part asks for it by this name, as for a place. */
const val SETTINGS = "SETTINGS"

/** The room the bar takes above the phone's own navigation area. */
@Composable
fun barHeight(): Dp = if (LocalDensity.current.fontScale >= LARGE_TEXT) 80.dp else 72.dp

/** The places that are words, in the order they stand in, each with its share of the room. The longest name gets the most. */
private val WORDS = listOf(Place.HOME to 1f, Place.DISCOVER to 1.45f, Place.YOU to 0.9f)

/**
 * One block of ink over the bottom of the screen, with small corners, so that it reads as one piece. Three places are words, and after
 * a thin line comes the plus, which makes something new.
 *
 * @param waiting a place where something waits for the person.
 * @param opening true from a tap on the plus until the making chat, which is another task, covers this one. The plus
 * stays pressed for that long, so the tap is answered at once.
 */
@Composable
fun PlacesBar(
    place: Place,
    onGo: (Place) -> Unit,
    modifier: Modifier = Modifier,
    waiting: Place? = null,
    opening: Boolean = false,
) {
    val colors = LocalPlatformColors.current
    val haptics = rememberHaptics()
    val go = { to: Place ->
        if (to != place) haptics.tick()
        onGo(to)
    }
    val scale = LocalDensity.current.fontScale
    // The names stop growing at some point, because all three must fit.
    val name = minOf(14 * scale, if (LocalConfiguration.current.screenWidthDp < 400) 16f else 18f) / scale
    // One mark for all of them. It travels to the place that is open and takes its width on the way.
    val spots = remember { mutableStateMapOf<Place, Pair<Float, Float>>() }
    val left = remember { Animatable(0f) }
    val wide = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    val spot = spots[place]
    LaunchedEffect(spot) {
        val (x, width) = spot ?: return@LaunchedEffect
        // It starts where it belongs. Only a change of place is a journey.
        if (!placed) {
            left.snapTo(x)
            wide.snapTo(width)
            placed = true
            return@LaunchedEffect
        }
        launch { left.animateTo(x, Motion.settle()) }
        wide.animateTo(width, Motion.settle())
    }
    Box(
        // What scrolls fades out behind the bar, so no words show in the gap below it.
        modifier.fillMaxWidth().background(
            Brush.verticalGradient(
                0f to colors.board.copy(alpha = 0f),
                0.6f to colors.board.copy(alpha = 0.92f),
                1f to colors.board,
            ),
        )
            .windowInsetsPadding(WindowInsets.navigationBars).height(barHeight()).padding(
                horizontal = Space.L.dp,
                vertical = Space.S.dp,
            ),
        Alignment.Center,
    ) {
        // No wider than a hand reaches on a tablet or a phone on its side.
        Surface(Modifier.widthIn(max = 480.dp).fillMaxSize(), shape = BLOCK_SHAPE, color = colors.ink) {
            Row(
                Modifier.padding(AROUND.dp).selectableGroup().drawBehind {
                    // In the very first frame it is drawn where the name was just placed, so the bar never shows without it.
                    val (x, width) = if (placed) left.value to wide.value else spots[place] ?: return@drawBehind
                    drawRoundRect(colors.board, Offset(x, 0f), size.copy(width = width), CornerRadius(MARK.dp.toPx()))
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for ((item, share) in WORDS) {
                    val on = item == place
                    val ink by animateColorAsState(if (on) colors.ink else colors.board, Motion.move(), label = "name")
                    val touch = remember { MutableInteractionSource() }
                    val down by touch.collectIsPressedAsState()
                    val press by animateFloatAsState(if (down && !on) 1f else 0f, Motion.tap(), label = "press")
                    Box(
                        Modifier.weight(share).fillMaxHeight().onPlaced {
                            spots[item] = it.positionInParent().x to it.size.width.toFloat()
                        }
                            .pressed(touch, enabled = !on).clip(MARK_SHAPE)
                            .selectable(on, touch, null, role = Role.Tab) {
                                go(item)
                            }
                            .drawBehind { if (press > 0f) drawRect(colors.board, alpha = 0.16f * press) }
                            .semantics { if (item == waiting) stateDescription = "Something needs you" },
                        Alignment.Center,
                    ) {
                        Text(
                            item.title,
                            color = ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontSize = name.sp,
                                lineHeight = (name * 1.3f).sp,
                            ),
                        )
                        if (item == waiting && !on) Box(
                            Modifier.align(Alignment.TopEnd).offset((-7).dp, 7.dp).size(7.dp).background(
                                ink,
                                CircleShape,
                            ),
                        )
                    }
                }
                // It keeps the plus, which does something, apart from the places, which only show something.
                Box(
                    Modifier.padding(horizontal = AROUND.dp).width(1.dp).fillMaxHeight().background(
                        colors.board.copy(alpha = 0.3f),
                    ),
                )
                val making = place == Place.MAKE
                val touch = remember { MutableInteractionSource() }
                val plus by animateColorAsState(if (making) colors.ink else colors.board, Motion.move(), label = "plus")
                val down by touch.collectIsPressedAsState()
                // It is let go while the other task covers it, so on the way back there is nothing left to watch.
                val was = remember { booleanArrayOf(false) }
                val held by animateFloatAsState(
                    if (down || opening) 1f else 0f,
                    if (was[0] && !opening) snap() else Motion.tap(),
                    label = "press",
                )
                SideEffect { was[0] = opening }
                Box(
                    Modifier.width(Size.TOUCH.dp).fillMaxHeight().onPlaced {
                        spots[Place.MAKE] = it.positionInParent().x to it.size.width.toFloat()
                    }
                        .graphicsLayer {
                            scaleX = 1f - 0.08f * held
                            scaleY = scaleX
                        }.clip(MARK_SHAPE)
                        .selectable(making, touch, null, role = Role.Tab) { go(Place.MAKE) }
                        .drawBehind { if (held > 0f && !making) drawRect(colors.board, alpha = 0.28f * held) }
                        .semantics { contentDescription = Place.MAKE.title },
                    Alignment.Center,
                ) { Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(Size.ICON.dp), tint = plus) }
            }
        }
    }
}

/** The room around the mark, and its corners, which run beside those of the block. */
private val BLOCK_SHAPE = RoundedCornerShape(16.dp)
private const val AROUND = 5
private const val MARK = 11
private val MARK_SHAPE = RoundedCornerShape(MARK.dp)

/** Something to tap that gives way a little under the finger, and turns back at once if the finger leaves. */
@Composable
internal fun Modifier.tappable(label: String? = null, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    return pressed(touch).clickable(touch, null, onClickLabel = label, role = Role.Button, onClick = onClick)
}

/** A picture from an app. It fills the whole shape. */
@Composable
fun Picture(modifier: Modifier, art: @Composable () -> Unit) = Surface(
    modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainer,
) { art() }

/** A picture with a name and one line under it. */
@Composable
fun PictureCard(
    name: String,
    line: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 132.dp,
    art: @Composable () -> Unit,
) = Column(modifier.tappable(onClick = onClick)) {
    Picture(Modifier.height(height), art)
    Column(Modifier.padding(horizontal = Space.XS.dp, vertical = Space.S.dp)) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        Support(line)
    }
}

/** Two things beside each other, or under each other when the text is large. */
@Composable
fun SideBySide(
    modifier: Modifier = Modifier,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    if (LocalDensity.current.fontScale >= LARGE_TEXT) Column(modifier, Arrangement.spacedBy(Space.S.dp)) {
        first(Modifier.fillMaxWidth())
        second(Modifier.fillMaxWidth())
    } else Row(modifier, Arrangement.spacedBy(Space.M.dp)) {
        first(Modifier.weight(1f))
        second(Modifier.weight(1f))
    }
}

/** What happened, and a small button for it at the end of the line, or below it when the text is large. */
@Composable
fun TextAndAction(
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)?,
    text: @Composable ColumnScope.() -> Unit,
) {
    if (LocalDensity.current.fontScale >= LARGE_TEXT) Column(modifier, Arrangement.spacedBy(Space.XS.dp)) {
        text()
        action?.invoke()
    }
    else Row(modifier, Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(Space.XS.dp), content = text)
        action?.invoke()
    }
}

/** Things of one kind on one card, with a thin line between them. */
@Composable
fun <T> Rows(items: List<T>, modifier: Modifier = Modifier, row: @Composable ColumnScope.(T) -> Unit) = Surface(
    modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(Modifier.padding(horizontal = Space.L.dp, vertical = Space.XS.dp)) {
        items.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(color = LocalPlatformColors.current.line.copy(alpha = 0.5f))
            Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) { row(item) }
        }
    }
}
