package dev.miniapp.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Size

/** The sign of a draft: blue construction lines that run past the corners. Never used for anything finished. */
@Composable
fun Modifier.draftFrame(): Modifier {
    val color = LocalPlatformColors.current.draftLine
    return drawWithContent {
        drawContent()
        val over = Size.DRAFT_OVERRUN.dp.toPx()
        val stroke = Size.DRAFT_STROKE.dp.toPx()
        for (y in listOf(0f, size.height)) drawLine(color, Offset(-over, y), Offset(size.width + over, y), stroke)
        for (x in listOf(0f, size.width)) drawLine(color, Offset(x, -over), Offset(x, size.height + over), stroke)
    }
}

/** Marks where the gallery's rows and columns cross. */
@Composable
internal fun Modifier.pins(): Modifier {
    val color = LocalPlatformColors.current.control
    return drawWithContent {
        drawContent()
        for (x in listOf(0f, size.width / 2, size.width)) drawCircle(color, 2.dp.toPx(), Offset(x, 0f))
    }
}
