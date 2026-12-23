package dev.miniapp.assistant

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

internal val LocalLook = staticCompositionLocalOf { LightLook }

/** Blue pencil, as in the platform. Blue marks only what is not settled yet. */
@Composable
internal fun AssistantLook(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val c = if (dark) DarkLook else LightLook
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.ink, onPrimary = c.sheet, secondary = c.ink, onSecondary = c.sheet,
        tertiary = c.draftText, onTertiary = c.sheet, background = c.board, onBackground = c.ink,
        surface = c.board, onSurface = c.ink, surfaceVariant = c.sheetInset, onSurfaceVariant = c.inkSoft,
        surfaceTint = Color.Transparent, surfaceContainer = c.sheet, surfaceContainerHigh = c.sheetInset,
        surfaceContainerHighest = c.sheetInset, outline = c.control, outlineVariant = c.line, error = c.danger,
    )
    CompositionLocalProvider(LocalLook provides c) { MaterialTheme(scheme, shapes, typography, content) }
}

private val shapes = Shapes(
    small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(24.dp),
)

private val typography = Typography(
    headlineLarge = style(28, 32, 560, -0.02),
    titleLarge = style(20, 25, 560, -0.01),
    bodyLarge = style(16, 24, 400), bodyMedium = style(16, 24, 400), bodySmall = style(14, 20, 400),
    labelLarge = style(16, 24, 600), labelMedium = style(14, 20, 400),
)

@OptIn(ExperimentalTextApi::class)
private fun style(size: Int, line: Int, weight: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = FontFamily(
        Font(R.font.instrument_sans, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight))),
    ),
    fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.em,
)
