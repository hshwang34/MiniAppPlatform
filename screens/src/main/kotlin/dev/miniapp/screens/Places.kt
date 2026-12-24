package dev.miniapp.screens

import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/** The four main places. */
enum class Place(val title: String) { HOME("Home"), DISCOVER("Playground"), MAKE("Make"), YOU("You") }

/** The room the bar takes above the phone's own navigation area. */
@Composable
fun barHeight(): Dp = if (LocalDensity.current.fontScale >= LARGE_TEXT) 80.dp else 72.dp

/**
 * It floats over the screen. Three places are words, and making something has a round button of its own.
 *
 * @param waiting a place where something waits for the person.
 */
@Composable
fun PlacesBar(place: Place, onGo: (Place) -> Unit, modifier: Modifier = Modifier, waiting: Place? = null) {
    val colors = LocalPlatformColors.current
    // The ring keeps it apart from any picture that scrolls under it.
    val ring = BorderStroke(3.dp, colors.board)
    // The names stop growing at some point, because all three must fit.
    val name = minOf(15 * LocalDensity.current.fontScale, 18f) / LocalDensity.current.fontScale
    Row(
        // What scrolls fades out behind the bar, so no words show in the gap below it.
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to colors.board.copy(alpha = 0f), 0.6f to colors.board.copy(alpha = 0.92f), 1f to colors.board))
            .windowInsetsPadding(WindowInsets.navigationBars).height(barHeight()).padding(bottom = Space.S.dp).selectableGroup(),
        Arrangement.spacedBy(Space.XS.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        Surface(Modifier.fillMaxHeight(), shape = CircleShape, color = colors.ink, border = ring) {
            Row(Modifier.padding(7.dp)) {
                for (item in listOf(Place.HOME, Place.DISCOVER, Place.YOU)) {
                    val on = item == place
                    val ground by animateColorAsState(if (on) colors.sheet else colors.ink, tween(MotionMillis.MOVE), label = "place")
                    val ink by animateColorAsState(if (on) colors.ink else colors.sheet, tween(MotionMillis.MOVE), label = "name")
                    Box(
                        Modifier.fillMaxHeight().clip(CircleShape).selectable(on, role = Role.Tab) { onGo(item) }.background(ground)
                            .semantics { if (item == waiting) stateDescription = "Something needs you" }.padding(horizontal = 17.dp),
                        Alignment.Center,
                    ) {
                        Text(item.title, color = ink, maxLines = 1, style = MaterialTheme.typography.titleSmall.copy(fontSize = name.sp, lineHeight = (name * 1.3f).sp))
                        if (item == waiting && !on) Box(Modifier.align(Alignment.TopEnd).offset(9.dp, 11.dp).size(7.dp).background(ink, CircleShape))
                    }
                }
            }
        }
        val making = place == Place.MAKE
        Surface(
            Modifier.fillMaxHeight().aspectRatio(1f).clip(CircleShape).selectable(making, role = Role.Tab) { onGo(Place.MAKE) }.semantics { contentDescription = Place.MAKE.title },
            shape = CircleShape, color = if (making) colors.sheet else colors.ink, contentColor = if (making) colors.ink else colors.sheet, border = ring,
        ) { Box(contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(Size.ICON.dp)) } }
    }
}

/** Something to tap that gives way a little under the finger, and turns back at once if the finger leaves. */
@Composable
internal fun Modifier.tappable(label: String? = null, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(MotionMillis.TAP), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(touch, null, onClickLabel = label, role = Role.Button, onClick = onClick)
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
