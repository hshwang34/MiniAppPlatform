package dev.miniapp.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Size

/** The sign of a draft: blue construction lines that run past the corners. Never used for anything finished. [there] fades them out from 1 to 0. [overrun] is shorter where frames stand side by side, so that their lines never meet. */
@Composable
fun Modifier.draftFrame(there: Float = 1f, overrun: Dp = Size.DRAFT_OVERRUN.dp): Modifier {
    val color = LocalPlatformColors.current.draftLine
    return drawWithContent {
        drawContent()
        if (there <= 0f) return@drawWithContent
        val over = overrun.toPx() * there
        val stroke = Size.DRAFT_STROKE.dp.toPx()
        for (y in listOf(0f, size.height)) drawLine(
            color,
            Offset(-over, y),
            Offset(size.width + over, y),
            stroke,
            alpha = there,
        )
        for (x in listOf(0f, size.width)) drawLine(
            color,
            Offset(x, -over),
            Offset(x, size.height + over),
            stroke,
            alpha = there,
        )
    }
}
