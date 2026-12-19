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
// Glyphs outside the display font (CJK) resolve through the platform
// Typeface fallback chain (Noto Sans JP/KR on device), so mixed Latin/CJK
// rows do not jump baseline. Compose FontFamily cannot splice a generic
// family into a loaded-font family in this version.
private val sonoraFontFamily = sonoraSans

private fun sonoraType(size: Int, height: Int, weight: FontWeight = FontWeight.Normal, tracking: Float = 0f) = TextStyle(
    fontFamily = sonoraFontFamily,
    fontSize = size.sp,
    lineHeight = height.sp,
    fontWeight = weight,
    letterSpacing = tracking.sp,
    fontFeatureSettings = "tnum",
)

/** Spec text-style tokens (DESIGN.md §4.1) built on the shared family. */
object SonoraTextStyles {
    val displayTitle = sonoraType(28, 34, FontWeight.Bold, -0.5f)
    val playerTitle = sonoraType(22, 28, FontWeight.SemiBold, -0.3f)
    val playerArtist = sonoraType(16, 22, FontWeight.Normal, -0.1f)
    val lyricActive = sonoraType(27, 34, FontWeight.Bold, -0.4f)
    val lyricInactive = sonoraType(21, 28, FontWeight.Medium, -0.2f)
    val lyricSecondary = sonoraType(22, 26, FontWeight.Medium)
    val sectionHeader = sonoraType(18, 24, FontWeight.SemiBold, -0.2f)
    val bodyRow = sonoraType(15, 20, FontWeight.Medium)
    val labelMicro = sonoraType(11, 14, FontWeight.Medium, 0.4f)
}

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
