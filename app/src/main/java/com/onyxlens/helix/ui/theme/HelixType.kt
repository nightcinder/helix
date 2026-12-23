package com.onyxlens.helix.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.onyxlens.helix.R

/**
 * Hanken Grotesk, one variable file (SIL Open Font License, see assets/licenses). Only these three weights are used.
 */
@OptIn(ExperimentalTextApi::class)
private fun hanken(weight: FontWeight) = Font(
    resId = R.font.hanken_grotesk,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val HelixFontFamily = FontFamily(
    hanken(FontWeight.Normal),
    hanken(FontWeight.Medium),
    hanken(FontWeight.SemiBold),
)

/** Tabular figures, so a number that updates does not move its neighbours. */
private const val TABULAR_FIGURES = "tnum"

private fun TextStyle.helix(size: TextUnit, line: TextUnit, weight: FontWeight = FontWeight.Normal) = copy(
    fontFamily = HelixFontFamily,
    fontSize = size,
    lineHeight = line,
    fontWeight = weight,
    letterSpacing = 0.sp,
    fontFeatureSettings = TABULAR_FIGURES,
)

/** Six sizes: 14, 16, 20, 24, 32, 56. 14sp is the floor, because smaller text is not legible on the glasses. */
internal val HelixTypography = Typography().run {
    Typography(
        displayLarge = displayLarge.helix(56.sp, 64.sp, FontWeight.SemiBold),
        displayMedium = displayMedium.helix(56.sp, 64.sp, FontWeight.SemiBold),
        displaySmall = displaySmall.helix(32.sp, 40.sp, FontWeight.SemiBold),
        headlineLarge = headlineLarge.helix(32.sp, 40.sp, FontWeight.SemiBold),
        headlineMedium = headlineMedium.helix(24.sp, 32.sp, FontWeight.SemiBold),
        headlineSmall = headlineSmall.helix(24.sp, 32.sp, FontWeight.SemiBold),
        titleLarge = titleLarge.helix(20.sp, 28.sp, FontWeight.SemiBold),
        titleMedium = titleMedium.helix(16.sp, 24.sp, FontWeight.Medium),
        titleSmall = titleSmall.helix(16.sp, 24.sp, FontWeight.Medium),
        bodyLarge = bodyLarge.helix(16.sp, 24.sp),
        bodyMedium = bodyMedium.helix(14.sp, 20.sp),
        bodySmall = bodySmall.helix(14.sp, 20.sp),
        labelLarge = labelLarge.helix(14.sp, 20.sp, FontWeight.Medium),
        labelMedium = labelMedium.helix(14.sp, 20.sp, FontWeight.Medium),
        labelSmall = labelSmall.helix(14.sp, 20.sp, FontWeight.Medium),
    )
}
