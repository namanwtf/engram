package io.github.namanwtf.engram.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.TextStyles
import top.yukonga.miuix.kmp.theme.defaultTextStyles

/**
 * No fixed line heights anywhere. A fixed line height clips the stacked marks of Devanagari (and grows wrong at large font sizes);
 * leaving it unspecified lets the font choose, so Hindi and English both fit. No extra letter spacing either: the system font as it
 * is, the way HyperOS sets it (D201).
 */
private fun TextStyle.natural() = copy(lineHeight = TextUnit.Unspecified, letterSpacing = 0.sp)

private val Base = Typography()

/**
 * The Material 3 type scale mapped to miuix's sizes (D201): titles 32, 24, 20 and 17, body 16 and 14, notes 13 and 11. The screens
 * still drawn with Material components read like the miuix ones.
 */
val EngramTypography = Typography(
    displayLarge = Base.displayLarge.natural(),
    displayMedium = Base.displayMedium.natural(),
    displaySmall = Base.displaySmall.copy(fontSize = 34.sp).natural(),
    headlineLarge = Base.headlineLarge.copy(fontSize = 32.sp).natural(),
    headlineMedium = Base.headlineMedium.copy(fontSize = 26.sp).natural(),
    headlineSmall = Base.headlineSmall.copy(fontSize = 22.sp).natural(),
    titleLarge = Base.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Medium).natural(),
    titleMedium = Base.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium).natural(),
    titleSmall = Base.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium).natural(),
    bodyLarge = Base.bodyLarge.copy(fontSize = 16.sp).natural(),
    bodyMedium = Base.bodyMedium.copy(fontSize = 14.sp).natural(),
    bodySmall = Base.bodySmall.copy(fontSize = 13.sp).natural(),
    labelLarge = Base.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium).natural(),
    labelMedium = Base.labelMedium.copy(fontSize = 13.sp).natural(),
    labelSmall = Base.labelSmall.copy(fontSize = 11.sp).natural(),
)

/** miuix's own text styles, with the paragraph's fixed line height taken out for Devanagari. */
val EngramMiuixText: TextStyles = defaultTextStyles(paragraph = TextStyle(fontSize = 17.sp))
