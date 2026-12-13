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
        Font(R.font.sonora_roboto, weight = weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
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
    titleMedium = sonoraType(16, 22, FontWeight.SemiBold),
    titleSmall = sonoraType(14, 20, FontWeight.Medium),
    bodyLarge = sonoraType(16, 24),
    bodyMedium = sonoraType(14, 21),
    bodySmall = sonoraType(12, 18),
    labelLarge = sonoraType(14, 20, FontWeight.Medium),
    labelMedium = sonoraType(12, 18, FontWeight.Medium),
    labelSmall = sonoraType(11, 16, FontWeight.Medium),
)
