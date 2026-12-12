package io.github.namanwtf.engram.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit

/**
 * The Material 3 type scale with the fixed line heights removed. A fixed line height clips the stacked marks of Devanagari
 * (and grows wrong at large font sizes); leaving it unspecified lets the font choose, so Hindi and English both fit.
 */
private fun TextStyle.natural() = copy(lineHeight = TextUnit.Unspecified)

private val Base = Typography()

val EngramTypography = Typography(
    displayLarge = Base.displayLarge.natural(),
    displayMedium = Base.displayMedium.natural(),
    displaySmall = Base.displaySmall.natural(),
    headlineLarge = Base.headlineLarge.natural(),
    headlineMedium = Base.headlineMedium.natural(),
    headlineSmall = Base.headlineSmall.natural(),
    titleLarge = Base.titleLarge.natural(),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.Medium).natural(),
    titleSmall = Base.titleSmall.natural(),
    bodyLarge = Base.bodyLarge.natural(),
    bodyMedium = Base.bodyMedium.natural(),
    bodySmall = Base.bodySmall.natural(),
    labelLarge = Base.labelLarge.natural(),
    labelMedium = Base.labelMedium.natural(),
    labelSmall = Base.labelSmall.natural(),
)
