package dev.miniapp.platform.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.miniapp.platform.R

/** Blue marks what is not decided yet, so it is used only for a waiting change. See docs/design. */
internal val LocalPlatformColors = staticCompositionLocalOf { LightColors }

/** The Blue pencil look. It follows dark mode, but never the wallpaper, whose blue would mean "undecided". */
@Composable
fun PlatformTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (dark) DarkColors else LightColors
    val scheme = remember(dark) { scheme(colors, dark) }
    val fontScale = LocalDensity.current.fontScale
    val typography = remember(fontScale) { typography(fontScale) }
    CompositionLocalProvider(LocalPlatformColors provides colors) {
        MaterialTheme(scheme, shapes, typography, content)
    }
}

/**
 * Every role is set, so that no color of Material's own can appear. Material finds the text color on a card by
 * comparing backgrounds, so the card color must not also be the background of an error or a variant.
 */
private fun scheme(c: PlatformColors, dark: Boolean): ColorScheme =
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.ink, onPrimary = c.sheet, primaryContainer = c.sheetInset, onPrimaryContainer = c.ink,
        inversePrimary = c.sheet,
        secondary = c.ink, onSecondary = c.sheet, secondaryContainer = c.ink, onSecondaryContainer = c.sheet,
        tertiary = c.draftText, onTertiary = c.sheet,
        tertiaryContainer = c.draftFill, onTertiaryContainer = c.onDraft,
        background = c.board, onBackground = c.ink, surface = c.board, onSurface = c.ink,
        surfaceVariant = c.sheetInset, onSurfaceVariant = c.inkSoft, surfaceTint = Color.Transparent,
        inverseSurface = c.ink, inverseOnSurface = c.sheet,
        error = c.danger, onError = c.sheet,
        errorContainer = c.danger, onErrorContainer = c.sheet,
        outline = c.control, outlineVariant = c.line, scrim = Color.Black,
        surfaceBright = c.sheet, surfaceDim = c.board, surfaceContainerLowest = c.board,
        surfaceContainerLow = c.sheet, surfaceContainer = c.sheet, surfaceContainerHigh = c.sheetInset,
        surfaceContainerHighest = c.sheetInset,
    )

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.CHECK.dp),
    small = RoundedCornerShape(Radius.CHIP.dp),
    medium = RoundedCornerShape(Radius.BUTTON.dp),
    large = RoundedCornerShape(Radius.TILE.dp),
    extraLarge = RoundedCornerShape(Radius.SHEET.dp),
)

private fun typography(fontScale: Float): Typography {
    // Android 14 already lets large text grow more slowly. Earlier versions need help with that.
    val slower = if (Build.VERSION.SDK_INT >= 34 || fontScale <= 1f) 1f else (1 + (fontScale - 1) * 0.4f) / fontScale
    val title = TypeTokens.title.style(slower)
    val heading = TypeTokens.heading.style(slower)
    val body = TypeTokens.body.style()
    val strong = TypeTokens.body.style(weight = 600)
    val support = TypeTokens.support.style()
    val note = TypeTokens.note.style()
    return Typography(
        displayLarge = title, displayMedium = title, displaySmall = title,
        headlineLarge = title, headlineMedium = title, headlineSmall = heading,
        titleLarge = heading, titleMedium = strong, titleSmall = strong,
        bodyLarge = body, bodyMedium = body, bodySmall = support,
        labelLarge = strong, labelMedium = support, labelSmall = note,
    )
}

private fun TypeToken.style(factor: Float = 1f, weight: Int = this.weight) = TextStyle(
    fontFamily = instrumentSans(weight, width),
    fontWeight = FontWeight(weight),
    fontSize = (size * factor).sp,
    lineHeight = (line * factor).sp,
    letterSpacing = tracking.em,
)

/** One variable font file holds every weight and width. Other alphabets fall back to the phone's own font. */
@OptIn(ExperimentalTextApi::class)
private fun instrumentSans(weight: Int, width: Float) = FontFamily(
    Font(
        R.font.instrument_sans,
        FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
    ),
)
