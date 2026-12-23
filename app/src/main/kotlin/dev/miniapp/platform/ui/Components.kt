package dev.miniapp.platform.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Size
import dev.miniapp.design.WideButton
import dev.miniapp.design.buttonColors

// What stands for a decision stays in the platform, and out of the design module that the companion app uses too.

/** Approves a change the assistant suggested. Nothing else on a screen may be filled with blue. */
@Composable
internal fun ApproveButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean) {
    val platform = LocalPlatformColors.current
    WideButton(text, onClick, modifier, enabled, buttonColors(platform.draftFill, platform.onDraft))
}

/** Marks a draft: lines that run past its corners. It needs [Size.DRAFT_OVERRUN] of free space around it. */
internal fun Modifier.draftFrame(color: Color) = drawWithContent {
    drawContent()
    val past = Size.DRAFT_OVERRUN.dp.toPx()
    val width = Size.DRAFT_STROKE.dp.toPx()
    for (x in listOf(0f, size.width)) drawLine(color, Offset(x, -past), Offset(x, size.height + past), width)
    for (y in listOf(0f, size.height)) drawLine(color, Offset(-past, y), Offset(size.width + past, y), width)
}
