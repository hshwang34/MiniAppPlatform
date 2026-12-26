package dev.miniapp.screens

import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import dev.miniapp.design.Size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import dev.miniapp.design.Motion
import dev.miniapp.design.pressed
import dev.miniapp.design.rememberHaptics
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/** The four main places. */
enum class Place(val title: String) { HOME("Home"), DISCOVER("Playground"), MAKE("Make"), YOU("You") }

/** The room the bar takes above the phone's own navigation area. */
@Composable
fun barHeight(): Dp = if (LocalDensity.current.fontScale >= LARGE_TEXT) 80.dp else 72.dp

/** The three places that are words, in the order they stand in. */
private val WORDS = listOf(Place.HOME, Place.DISCOVER, Place.YOU)

/**
 * It floats over the screen. Three places are words, and making something has a round button of its own.
 *
 * @param waiting a place where something waits for the person.
 * @param opening true from a tap on the round button until the making chat, which is another task, covers this one.
 * The button stays pressed for that long, so the tap is answered at once.
 */
@Composable
fun PlacesBar(place: Place, onGo: (Place) -> Unit, modifier: Modifier = Modifier, waiting: Place? = null, opening: Boolean = false) {
    val colors = LocalPlatformColors.current
    val haptics = rememberHaptics()
    val go = { to: Place -> if (to != place) haptics.tick(); onGo(to) }
    // The ring keeps it apart from any picture that scrolls under it.
    val ring = BorderStroke(3.dp, colors.board)
    val scale = LocalDensity.current.fontScale
    val narrow = LocalConfiguration.current.screenWidthDp < 400
    // The names stop growing at some point, because all three must fit. A narrow phone gives them less room around.
    val name = minOf(15 * scale, if (narrow) 16f else 18f) / scale
    val around = if (narrow && scale >= LARGE_TEXT) 10.dp else 17.dp
    Row(
        // What scrolls fades out behind the bar, so no words show in the gap below it.
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to colors.board.copy(alpha = 0f), 0.6f to colors.board.copy(alpha = 0.92f), 1f to colors.board))
            .windowInsetsPadding(WindowInsets.navigationBars).height(barHeight()).padding(bottom = Space.S.dp).padding(horizontal = Space.S.dp).selectableGroup(),
        Arrangement.spacedBy(Space.XS.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Surface(Modifier.fillMaxHeight().weight(1f, fill = false), shape = CircleShape, color = colors.ink, border = ring) {
            // One mark for all three. It travels to the place that is open and takes its width on the way.
            val spots = remember { mutableStateMapOf<Place, Pair<Float, Float>>() }
            val left = remember { Animatable(0f) }
            val wide = remember { Animatable(0f) }
            var placed by remember { mutableStateOf(false) }
            val spot = spots[place]
            LaunchedEffect(spot) {
                val (x, width) = spot ?: return@LaunchedEffect
                // It starts where it belongs. Only a change of place is a journey.
                if (!placed) { left.snapTo(x); wide.snapTo(width); placed = true; return@LaunchedEffect }
                launch { left.animateTo(x, Motion.settle()) }
                wide.animateTo(width, Motion.settle())
            }
            val there by animateFloatAsState(if (place in WORDS) 1f else 0f, Motion.move(), label = "mark")
            Row(
                Modifier.padding(7.dp).drawBehind {
                    // In the very first frame it is drawn where the name was just placed, so the bar never shows without it.
                    val (x, width) = if (placed) left.value to wide.value else spots[place] ?: return@drawBehind
                    if (there > 0f) drawRoundRect(colors.sheet, Offset(x, 0f), size.copy(width = width), CornerRadius(size.height / 2), alpha = there)
                },
            ) {
                for (item in WORDS) {
                    val on = item == place
                    val ink by animateColorAsState(if (on) colors.ink else colors.sheet, Motion.move(), label = "name")
                    val touch = remember { MutableInteractionSource() }
                    val down by touch.collectIsPressedAsState()
                    val press by animateFloatAsState(if (down && !on) 1f else 0f, Motion.tap(), label = "press")
                    Box(
                        Modifier.fillMaxHeight().onPlaced { spots[item] = it.positionInParent().x to it.size.width.toFloat() }
                            .pressed(touch, enabled = !on).clip(CircleShape).selectable(on, touch, null, role = Role.Tab) { go(item) }
                            .drawBehind { if (press > 0f) drawRect(colors.sheet, alpha = 0.16f * press) }
                            .semantics { if (item == waiting) stateDescription = "Something needs you" }.padding(horizontal = around),
                        Alignment.Center,
                    ) {
                        Text(
                            item.title, color = ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = name.sp, lineHeight = (name * 1.3f).sp),
                        )
                        if (item == waiting && !on) Box(Modifier.align(Alignment.TopEnd).offset(9.dp, 11.dp).size(7.dp).background(ink, CircleShape))
                    }
                }
            }
        }
        val making = place == Place.MAKE
        val touch = remember { MutableInteractionSource() }
        val ground by animateColorAsState(if (making) colors.sheet else colors.ink, Motion.move(), label = "make")
        val plus by animateColorAsState(if (making) colors.ink else colors.sheet, Motion.move(), label = "plus")
        val down by touch.collectIsPressedAsState()
        // It is let go while the other task covers it, so on the way back there is nothing left to watch.
        val was = remember { booleanArrayOf(false) }
        val small by animateFloatAsState(if (down || opening) 0.92f else 1f, if (was[0] && !opening) snap() else Motion.tap(), label = "press")
        SideEffect { was[0] = opening }
        Surface(
            Modifier.fillMaxHeight().aspectRatio(1f).graphicsLayer { scaleX = small; scaleY = small }.clip(CircleShape)
                .selectable(making, touch, LocalIndication.current, role = Role.Tab) { go(Place.MAKE) }
                .semantics { contentDescription = Place.MAKE.title },
            shape = CircleShape, color = ground, contentColor = plus, border = ring,
        ) {
            Box(Modifier.drawBehind { if (opening) drawRect(colors.sheet, alpha = 0.28f) }, Alignment.Center) {
                Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(Size.ICON.dp))
            }
        }
    }
}

/** Something to tap that gives way a little under the finger, and turns back at once if the finger leaves. */
@Composable
internal fun Modifier.tappable(label: String? = null, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    return pressed(touch).clickable(touch, null, onClickLabel = label, role = Role.Button, onClick = onClick)
}

/** A picture from an app. It fills the whole shape. */
@Composable
fun Picture(modifier: Modifier, art: @Composable () -> Unit) = Surface(
    modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
) { art() }

/** A picture with a name and one line under it. */
@Composable
fun PictureCard(name: String, line: String, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 132.dp, art: @Composable () -> Unit) =
    Column(modifier.tappable(onClick = onClick)) {
        Picture(Modifier.height(height), art)
        Column(Modifier.padding(horizontal = Space.XS.dp, vertical = Space.S.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Support(line)
        }
    }

/** Two things beside each other, or under each other when the text is large. */
@Composable
fun SideBySide(modifier: Modifier = Modifier, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (LocalDensity.current.fontScale >= LARGE_TEXT) Column(modifier, Arrangement.spacedBy(Space.S.dp)) {
        first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth())
    } else Row(modifier, Arrangement.spacedBy(Space.M.dp)) {
        first(Modifier.weight(1f)); second(Modifier.weight(1f))
    }
}

/** What happened, and a small button for it at the end of the line, or below it when the text is large. */
@Composable
fun TextAndAction(modifier: Modifier = Modifier, action: (@Composable () -> Unit)?, text: @Composable ColumnScope.() -> Unit) {
    if (LocalDensity.current.fontScale >= LARGE_TEXT) Column(modifier, Arrangement.spacedBy(Space.XS.dp)) { text(); action?.invoke() }
    else Row(modifier, Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(Space.XS.dp), content = text)
        action?.invoke()
    }
}

/** Things of one kind on one card, with a thin line between them. */
@Composable
fun <T> Rows(items: List<T>, modifier: Modifier = Modifier, row: @Composable ColumnScope.(T) -> Unit) = Surface(
    modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(Modifier.padding(horizontal = Space.L.dp, vertical = Space.XS.dp)) {
        items.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(color = LocalPlatformColors.current.line.copy(alpha = 0.5f))
            Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) { row(item) }
        }
    }
}
