package com.sonora.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.unit.sp
import com.sonora.R

@OptIn(ExperimentalTextApi::class)
private val sonoraSans = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map { weight ->
        Font(R.font.plus_jakarta_sans, weight = weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
    },
)

private fun sonoraType(size: Int, height: Int, weight: FontWeight = FontWeight.Normal, tracking: Float = 0f) = TextStyle(
    fontFamily = sonoraSans,
    fontSize = size.sp,
    lineHeight = height.sp,
    fontWeight = weight,
    letterSpacing = tracking.sp,
    fontFeatureSettings = "tnum",
)

val SonoraTypography = Typography(
    displayLarge = sonoraType(58, 64, FontWeight.ExtraBold, -0.75f),
    headlineLarge = sonoraType(36, 42, FontWeight.ExtraBold, -0.5f),
    headlineMedium = sonoraType(28, 34, FontWeight.Bold, -0.35f),
    headlineSmall = sonoraType(24, 30, FontWeight.Bold, -0.25f),
    titleLarge = sonoraType(21, 28, FontWeight.Bold, -0.2f),
    titleMedium = sonoraType(17, 23, FontWeight.SemiBold),
    titleSmall = sonoraType(15, 21, FontWeight.SemiBold),
    bodyLarge = sonoraType(17, 25, FontWeight.Medium),
    bodyMedium = sonoraType(15, 22, FontWeight.Medium),
    bodySmall = sonoraType(13, 19, FontWeight.Medium),
    labelLarge = sonoraType(15, 21, FontWeight.SemiBold),
    labelMedium = sonoraType(13, 19, FontWeight.SemiBold),
    labelSmall = sonoraType(12, 17, FontWeight.SemiBold),
)
