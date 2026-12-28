package com.sonora.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color

val SonoraWhite = SonoraTokens.TextPrimary
val SonoraSilver = SonoraTokens.TextSecondary
val SonoraAccent = SonoraTokens.Accent
val SonoraGlass = SonoraTokens.SurfaceFlat
val SonoraBorder = SonoraTokens.Hairline

internal object GlassTokens {
    val panel = RoundedCornerShape(28.dp)
    val mini = RoundedCornerShape(16.dp)
    val gutter = SonoraTokens.Gutter
    val gap = 6.dp
    val touch = 48.dp
    val elevation = 6.dp
    val rim = SonoraTokens.RimWidth
    val blur = 22.dp
    val fill = SonoraTokens.SurfaceGlassLight.copy(alpha = .52f)
    val opaque = SonoraTokens.SurfaceGlassLightFallback
    val selected = SonoraTokens.Accent
    val inactive = SonoraTokens.TextSecondary
    const val tintMillis = 550
    const val damping = .86f
}

internal val LocalReducedEffects = staticCompositionLocalOf { android.os.Build.VERSION.SDK_INT < 31 }
/** Explicit reduced-motion preference; adaptive low-frame-rate fallback is not an accessibility setting. */
internal val LocalReducedMotion = staticCompositionLocalOf { false }
internal val LocalPersistentLyricsControls = LocalReducedMotion
internal val LocalPureAmoled = staticCompositionLocalOf { false }
internal val LocalRenderingProfile = staticCompositionLocalOf { SonoraRenderProfile.Balanced }

@Composable
fun SonoraTheme(
    reducedEffects: Boolean = false,
    pureAmoled: Boolean = false,
    renderProfile: String = "Balanced",
    adaptiveDowngrade: Int = SonoraRenderQualityMonitor.downgradeLevel,
    content: @Composable () -> Unit,
) {
    val effectiveProfile = effectiveRenderProfile(renderProfile, adaptiveDowngrade)
    CompositionLocalProvider(LocalReducedEffects provides (
        reducedEffects || effectiveProfile == SonoraRenderProfile.Performance ||
            android.os.Build.VERSION.SDK_INT < 31 || SonoraAppMotion.systemAnimationsDisabled
    ), LocalReducedMotion provides (reducedEffects || SonoraAppMotion.systemAnimationsDisabled),
        LocalPureAmoled provides pureAmoled, LocalRenderingProfile provides effectiveProfile) {
        com.sonora.ui.LanguageProvider { DarkTheme(content) }
    }
}

@Composable
private fun DarkTheme(content: @Composable () -> Unit) {
    val language = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language
    val typography = if (language in setOf("ja", "ko", "zh")) {
        val system = androidx.compose.ui.text.font.FontFamily.Default
        SonoraTypography.copy(
            bodySmall = SonoraTypography.bodySmall.copy(fontFamily = system),
            bodyMedium = SonoraTypography.bodyMedium.copy(fontFamily = system),
            bodyLarge = SonoraTypography.bodyLarge.copy(fontFamily = system),
        )
    } else SonoraTypography
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = SonoraAccent, onPrimary = Color(0xFF1B170D),
            secondary = Color(0xFFCEC9D1), onSecondary = Color(0xFF26232B),
            background = if (LocalPureAmoled.current) SonoraTokens.CanvasAmoled else SonoraTokens.Canvas,
            surface = Color(0xFF111113),
            surfaceContainer = SonoraGlass, surfaceContainerHigh = SonoraTokens.SurfaceGlassHeavyFallback,
            surfaceVariant = Color(0xFF1C1C1E),
            onSurface = SonoraWhite, onBackground = SonoraWhite,
            onSurfaceVariant = SonoraSilver, outline = SonoraTokens.TextTertiary,
            outlineVariant = SonoraTokens.Hairline, error = Color(0xFFFFA8B7),
        ),
        typography = typography, content = content,
    )
}
