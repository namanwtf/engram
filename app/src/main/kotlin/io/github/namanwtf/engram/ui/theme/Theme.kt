package io.github.namanwtf.engram.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.LocalContentColor as MiuixContentColor
import top.yukonga.miuix.kmp.theme.darkColorScheme as miuixDark
import top.yukonga.miuix.kmp.theme.lightColorScheme as miuixLight

/**
 * The Engram palette (D201): the HyperOS look, the same on every phone. A soft grey page, white cards without outlines or shadows, one
 * accent blue for what can be switched, checked or pressed first, and red only for errors and for forgetting. No wallpaper colours.
 */
object EngramColors {
    /**
     * The accent in light mode: switches, checkboxes, links, the chosen filter and the one primary button of a screen. A deeper shade
     * of miuix's #3482FF, so that both white text on it (5.2:1) and it as text on the page (4.6:1) and on a card (5.2:1) pass 4.5:1.
     */
    val Accent = Color(0xFF2563EB)

    /**
     * The accent in dark mode: a lighter blue, read on black (7.7:1) and on a card (6.3:1); what is written on it is dark navy
     * ([OnAccentDark], 5.9:1), as white on any blue light enough to read on black is under 4.5:1.
     */
    val AccentDark = Color(0xFF5C9DFF)
    val OnAccentDark = Color(0xFF06204A)

    /** Errors and forgetting: 5.0:1 on the light page, 6.1:1 on a dark card. */
    val ErrorLight = Color(0xFFC62828)
    val ErrorDark = Color(0xFFFF6B5E)

    val PageLight = Color(0xFFF2F2F2)
    val CardLight = Color(0xFFFFFFFF)
    val PageDark = Color(0xFF000000)
    val CardDark = Color(0xFF1C1C1E)
}

private val MiuixLight: Colors = miuixLight(
    primary = EngramColors.Accent,
    primaryVariant = EngramColors.Accent,
    onTertiaryContainer = EngramColors.Accent,
    error = EngramColors.ErrorLight,
    surface = EngramColors.PageLight,
    surfaceContainer = EngramColors.CardLight,
    surfaceVariant = EngramColors.CardLight,
    background = EngramColors.CardLight,
    secondaryVariant = Color(0xFFEDEDED),
)

private val MiuixDark: Colors = miuixDark(
    primary = EngramColors.AccentDark,
    onPrimary = EngramColors.OnAccentDark,
    primaryVariant = EngramColors.AccentDark,
    error = EngramColors.ErrorDark,
    onTertiaryContainer = Color(0xFF7FB0FF),
    surface = EngramColors.PageDark,
    surfaceContainer = EngramColors.CardDark,
    surfaceContainerHigh = EngramColors.CardDark,
    surfaceVariant = EngramColors.CardDark,
    background = EngramColors.CardDark,
    secondaryVariant = Color(0xFF2C2C2E),
)

/**
 * Material 3, mapped to the same look, for every screen still drawn with Material components: the page is [ColorScheme.background],
 * every surface a card, a sheet or a dialog is drawn on is white (dark: [EngramColors.CardDark]), outlines are barely there, and the
 * secondary and tertiary roles are quiet greys and blues so nothing turns purple or pink. No tonal tint on raised surfaces: the tint is the surface's own colour
 * (a transparent tint would turn into a grey veil, as transparent is black at zero alpha).
 */
private val LightColors: ColorScheme = lightColorScheme(
    primary = EngramColors.Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6F0FF),
    onPrimaryContainer = Color(0xFF0B3C8C),
    inversePrimary = Color(0xFFA9C8FF),
    secondary = Color(0xFF5F6368),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEBEBEB),
    onSecondaryContainer = Color(0xFF1F1F1F),
    tertiary = Color(0xFF4F6B95),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE6ECF5),
    onTertiaryContainer = Color(0xFF1B2A40),
    background = EngramColors.PageLight,
    onBackground = Color(0xFF111111),
    surface = EngramColors.CardLight,
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFF0F0F0),
    onSurfaceVariant = Color(0xFF666666),
    surfaceTint = EngramColors.CardLight,
    inverseSurface = Color(0xFF2B2B2B),
    inverseOnSurface = Color(0xFFF2F2F2),
    error = EngramColors.ErrorLight,
    onError = Color.White,
    errorContainer = Color(0xFFFDEDEB),
    onErrorContainer = Color(0xFF5C0F08),
    outline = Color(0xFFBDBDBD),
    outlineVariant = Color(0xFFE6E6E6),
    scrim = Color.Black,
    surfaceBright = EngramColors.CardLight,
    surfaceDim = EngramColors.PageLight,
    surfaceContainerLowest = EngramColors.CardLight,
    surfaceContainerLow = EngramColors.CardLight,
    surfaceContainer = EngramColors.CardLight,
    surfaceContainerHigh = EngramColors.CardLight,
    surfaceContainerHighest = Color(0xFFEDEDED),
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = EngramColors.AccentDark,
    onPrimary = EngramColors.OnAccentDark,
    primaryContainer = Color(0xFF17305A),
    onPrimaryContainer = Color(0xFFD3E3FF),
    inversePrimary = Color(0xFF1F5FC8),
    secondary = Color(0xFFB0B0B0),
    onSecondary = Color(0xFF1C1C1E),
    secondaryContainer = Color(0xFF2C2C2E),
    onSecondaryContainer = Color(0xFFEDEDED),
    tertiary = Color(0xFF9DB4D8),
    onTertiary = Color(0xFF14243A),
    tertiaryContainer = Color(0xFF26324A),
    onTertiaryContainer = Color(0xFFDCE6F7),
    background = EngramColors.PageDark,
    onBackground = Color(0xFFF2F2F2),
    surface = EngramColors.CardDark,
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFFA3A3A3),
    surfaceTint = EngramColors.CardDark,
    inverseSurface = Color(0xFFE6E6E6),
    inverseOnSurface = Color(0xFF1C1C1E),
    error = EngramColors.ErrorDark,
    onError = Color(0xFF3B0904),
    errorContainer = Color(0xFF3A1310),
    onErrorContainer = Color(0xFFFFDAD5),
    outline = Color(0xFF5C5C5E),
    outlineVariant = Color(0xFF2C2C2E),
    scrim = Color.Black,
    surfaceBright = Color(0xFF2C2C2E),
    surfaceDim = EngramColors.PageDark,
    surfaceContainerLowest = EngramColors.PageDark,
    surfaceContainerLow = EngramColors.CardDark,
    surfaceContainer = EngramColors.CardDark,
    surfaceContainerHigh = EngramColors.CardDark,
    surfaceContainerHighest = Color(0xFF2C2C2E),
)

/** Whether [EngramTheme] is dark: the few colours the building blocks pick by hand (the bar's segments) follow it. */
val LocalDarkTheme = staticCompositionLocalOf { false }

/** The miuix corners (D201): cards about 20 dp, small things 12 dp. */
val EngramShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * The app's theme (D200, D201): [MiuixTheme] for the miuix components, over a Material 3 [MaterialTheme] mapped to the same look, so
 * the screens still drawn with Material components sit in the same family. Light and dark follow the system; there are no wallpaper
 * colours, so every phone (and every screenshot) looks the same.
 */
@Composable
fun EngramTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val miuix = if (dark) MiuixDark else MiuixLight
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, shapes = EngramShapes, typography = EngramTypography) {
        MiuixTheme(colors = miuix, textStyles = EngramMiuixText) {
            // MiuixTheme(colors) leaves miuix's content colour at black; text on a dark page needs it set
            CompositionLocalProvider(MiuixContentColor provides miuix.onSurface, LocalDarkTheme provides dark, content = content)
        }
    }
}
