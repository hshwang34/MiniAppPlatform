package dev.miniapp.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Space

/** One screen of a draft. The numbers of its [parts] are pixels of a picture that is [width] by [height]. */
class DrawnScreen(val title: String, val width: Int, val height: Int, val parts: List<DrawnPart>)

/** @param description tells a screen reader what it is. */
class DrawnPart(val id: String, val x: Int, val y: Int, val width: Int, val height: Int, val description: String)

/** The screens of a draft beside each other. Tapping one looks at it more closely. */
@Composable
fun DrawnScreens(screens: List<DrawnScreen>, height: Dp, onLook: (Int) -> Unit, picture: @Composable (Int) -> Unit) =
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(
            horizontal = Space.XL.dp,
            vertical = Space.M.dp,
        ),
        Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
    ) {
        screens.forEachIndexed { i, screen ->
            Box(
                Modifier.height(height).aspectRatio(
                    (screen.width.toFloat() / screen.height).coerceIn(0.4f, 1.5f),
                    matchHeightConstraintsFirst = true,
                )
                    .draftFrame().tappable("Look closer") { onLook(i) },
                Alignment.Center,
            ) { picture(i) }
        }
    }

/**
 * One screen of a draft, as large as there is room for. A tap says which part is meant, and does nothing else.
 *
 * @param seen false until the picture is there. Nobody can mean a part that they can't see.
 */
@Composable
fun ColumnScope.CloserLook(
    screen: DrawnScreen,
    picked: String?,
    seen: Boolean,
    onPart: (String) -> Unit,
    picture: @Composable () -> Unit,
) = BoxWithConstraints(
    Modifier.weight(1f).fillMaxWidth().padding(horizontal = Space.XL.dp, vertical = Space.M.dp),
    Alignment.Center,
) {
    val scale = minOf(maxWidth / screen.width, maxHeight / screen.height)
    val colors = LocalPlatformColors.current
    Box(Modifier.size(scale * screen.width, scale * screen.height).draftFrame(), Alignment.TopStart) {
        picture()
        if (seen) for (part in screen.parts) {
            val on = part.id == picked
            Box(
                // The picture never turns around for languages that are read from the right, so its parts don't either.
                Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(scale * part.x, scale * part.y).size(
                    scale * part.width,
                    scale * part.height,
                )
                    .then(
                        if (on) Modifier.background(colors.draftFill.copy(alpha = 0.35f)).border(
                            2.dp,
                            colors.draftLine,
                        ) else Modifier,
                    )
                    .selectable(on, role = Role.Button) { onPart(part.id) }
                    .semantics { contentDescription = part.description },
            )
        }
    }
}
