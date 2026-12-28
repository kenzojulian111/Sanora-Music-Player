package com.sonora.ui.glass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.sonora.ui.components.GlassTier
import com.sonora.ui.components.glassTier

/** Distances marked Px refer to the full-resolution display, before backdrop downsampling. */
@Immutable
internal data class LiquidGlassSpec(
    val blurRadiusDp: Int,
    val bevelWidthDp: Int,
    val refractionStrengthPx: Float,
    val chromaticDispersionPx: Float,
    val saturation: Float,
    val obsidianTintTop: Float,
    val obsidianTintBottom: Float,
    val specularStrength: Float,
    val iridescentRimAlpha: Float,
    val sheenAlpha: Float,
    val labelShade: Float,
    val elevationDp: Int,
    /** How much the sampled backdrop's luminance is compressed before blur (0.36 = white becomes 64% gray). */
    val luminanceCompression: Float = .36f,
) {
    val tint = Color(0xFF1A181B)
}

/** Material role is independent of the device's GPU capabilities. */
internal enum class LiquidGlassTier(val spec: LiquidGlassSpec) {
    // Small round controls follow the artwork almost clear (like reference
    // Liquid Glass): minimal dark tint/shade and little luminance compression,
    // so the sampled cover colors show through the blur. Glyphs are large
    // icons, held to a 3:1 non-text contrast floor by the spec test.
    LENS(LiquidGlassSpec(
        blurRadiusDp = 14, bevelWidthDp = 11, refractionStrengthPx = 10f, chromaticDispersionPx = 1.5f,
        saturation = 1.40f, obsidianTintTop = .11f, obsidianTintBottom = .14f,
        specularStrength = .42f, iridescentRimAlpha = .35f, sheenAlpha = .13f, labelShade = .27f, elevationDp = 6,
        luminanceCompression = .20f,
    )),
    CHROME(LiquidGlassSpec(
        blurRadiusDp = 22, bevelWidthDp = 9, refractionStrengthPx = 7f, chromaticDispersionPx = 1f,
        saturation = 1.34f, obsidianTintTop = .44f, obsidianTintBottom = .52f,
        specularStrength = .21f, iridescentRimAlpha = .17f, sheenAlpha = .08f, labelShade = .10f, elevationDp = 10,
    )),
    SURFACE(LiquidGlassSpec(
        blurRadiusDp = 28, bevelWidthDp = 7, refractionStrengthPx = 4f, chromaticDispersionPx = .65f,
        saturation = 1.28f, obsidianTintTop = .54f, obsidianTintBottom = .62f,
        specularStrength = .15f, iridescentRimAlpha = .11f, sheenAlpha = .065f, labelShade = .21f, elevationDp = 18,
    )),
}

/** A child receives the already filtered surface through normal alpha compositing. */
internal fun glassBackend(
    sdk: Int, reduced: Boolean, resumed: Boolean, hasSource: Boolean, parent: LiquidGlassTier?,
): GlassTier = glassTier(sdk, reduced || !resumed || !hasSource || parent != null)

internal fun clampedRadius(radiusPx: Float, width: Int, height: Int): Float =
    if (radiusPx.isFinite()) radiusPx.coerceIn(0f, minOf(width, height).coerceAtLeast(0) * .5f) else 0f

/** CPU equivalent of the AGSL edge mask. Its derivative also vanishes at the bevel boundary. */
internal fun glassEdgeWeight(distanceInsidePx: Float, bevelPx: Float): Float {
    if (bevelPx <= 0f || !bevelPx.isFinite() || !distanceInsidePx.isFinite()) return 0f
    val t = (distanceInsidePx / bevelPx).coerceIn(0f, 1f)
    return 1f - t * t * (3f - 2f * t)
}
