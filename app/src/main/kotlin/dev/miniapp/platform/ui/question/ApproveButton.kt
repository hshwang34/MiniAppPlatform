package dev.miniapp.platform.ui.question

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.WideButton
import dev.miniapp.design.buttonColors

/**
 * Approves a change the assistant suggested. Nothing else on a screen may be filled with blue. What stands for a decision
 * stays in the platform, and out of the design module that the online part uses too.
 */
@Composable
internal fun ApproveButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean) {
    val platform = LocalPlatformColors.current
    WideButton(text, onClick, modifier, enabled, buttonColors(platform.draftFill, platform.onDraft))
}
