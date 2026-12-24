package dev.miniapp.screens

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
enum class Place(val title: String, internal val icon: Int) {
    HOME("Home", R.drawable.ic_home), DISCOVER("Playground", R.drawable.ic_discover), MAKE("Make", R.drawable.ic_plus), YOU("You", R.drawable.ic_you),
}

/** The height of the bar without the phone's own navigation area. */
@Composable
fun barHeight(): Dp = if (LocalDensity.current.fontScale >= LARGE_TEXT) 84.dp else 68.dp

/** @param waiting a place where something waits for the person. */
@Composable
fun PlacesBar(place: Place, onGo: (Place) -> Unit, modifier: Modifier = Modifier, waiting: Place? = null) {
    val colors = LocalPlatformColors.current
    Column(modifier.fillMaxWidth().background(colors.sheet)) {
        HorizontalDivider(color = colors.line)
        Row(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(barHeight()).selectableGroup()) {
            for (item in Place.entries) {
                val on = item == place
                val ground by animateColorAsState(if (on) colors.ink else colors.sheet, tween(MotionMillis.MOVE), label = "place")
                val ink by animateColorAsState(if (on) colors.sheet else colors.ink, tween(MotionMillis.MOVE), label = "icon")
                Column(
                    Modifier.weight(1f).fillMaxSize().selectable(on, role = Role.Tab) { onGo(item) }
                        .semantics { if (item == waiting) stateDescription = "Something needs you" },
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Box {
                        Box(Modifier.size(52.dp, 30.dp).background(ground, CircleShape), Alignment.Center) {
                            Icon(painterResource(item.icon), null, Modifier.size(22.dp), tint = ink)
                        }
                        if (item == waiting && !on) Box(Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = 2.dp).size(8.dp).background(colors.danger, CircleShape))
                    }
                    // The longest name has a quarter of the width, so the names stop growing at some point.
                    val name = minOf(12 * LocalDensity.current.fontScale, 16f) / LocalDensity.current.fontScale
                    Text(
                        item.title, Modifier.padding(top = 2.dp), maxLines = 1,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = name.sp, lineHeight = (name * 1.33f).sp), fontWeight = if (on) FontWeight.SemiBold else null,
                    )
                }
            }
        }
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
internal fun Picture(modifier: Modifier, art: @Composable () -> Unit) = Surface(
    modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
) { art() }

/** A picture with a name and one line under it. */
@Composable
internal fun PictureCard(name: String, line: String, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 132.dp, art: @Composable () -> Unit) =
    Column(modifier.tappable(onClick = onClick)) {
        Picture(Modifier.height(height), art)
        Column(Modifier.padding(horizontal = Space.XS.dp, vertical = Space.S.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Support(line)
        }
    }

/** Two things beside each other, or under each other when the text is large. */
@Composable
internal fun SideBySide(modifier: Modifier = Modifier, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (LocalDensity.current.fontScale >= LARGE_TEXT) Column(modifier, Arrangement.spacedBy(Space.S.dp)) {
        first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth())
    } else Row(modifier, Arrangement.spacedBy(Space.M.dp)) {
        first(Modifier.weight(1f)); second(Modifier.weight(1f))
    }
}
