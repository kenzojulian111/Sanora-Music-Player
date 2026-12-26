package com.sonora.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * SONORA v2 design tokens (DESIGN.md §2): the single source for canvas,
 * surfaces, borders, accent, text and scrim values. Presentation layer only;
 * nothing here may depend on playback or screen state.
 */
object SonoraTokens {
    // Backgrounds
    val Canvas = Color(0xFF08080B)
    val CanvasAmoled = Color(0xFF000000)

    // Surfaces
    val SurfaceFlat = Color(0xFF141418).copy(alpha = 0.60f)
    val SurfaceGlassLight = Color(0xFF141418)
    val SurfaceGlassHeavy = Color(0xFF0C0C10).copy(alpha = 0.88f)
    val SurfaceGlassLightFallback = Color(0xFF18181D).copy(alpha = 0.96f)
    val SurfaceGlassHeavyFallback = Color(0xFF101014)

    // Borders
    val Hairline = Color.White.copy(alpha = 0.06f)
    val RimTop = Color.White.copy(alpha = 0.18f)
    val RimBottom = Color.White.copy(alpha = 0.05f)
    val HairlineWidth = 0.5.dp
    val RimWidth = 0.75.dp

    // Accent (sole chromatic accent)
    val Accent = Color(0xFFE3C57E)
    val AccentContainer = Accent.copy(alpha = 0.16f)
    val AccentBorder = Accent.copy(alpha = 0.40f)
    val AccentBorderWidth = 1.dp

    // Text
    val TextPrimary = Color(0xFFF5F5F7)
    val TextSecondary = TextPrimary.copy(alpha = 0.64f)
    val TextTertiary = TextPrimary.copy(alpha = 0.42f)

    // Status (always paired with shape/icon/text, never color alone)
    val Verified = Accent
    val Unverified = TextPrimary.copy(alpha = 0.42f)

    // Spacing / geometry
    val Gutter = 16.dp
    val GutterNowPlaying = 20.dp
    val CardRadius = 16.dp
    val ThumbnailRadius = 12.dp
    val PillRadius = 999.dp

    /** Top scrim: canvas at 78% fading to transparent (statusBar + 28dp tall). */
    fun scrimTopBrush(pureAmoled: Boolean = false): Brush = Brush.verticalGradient(
        listOf((if (pureAmoled) CanvasAmoled else Canvas).copy(alpha = 0.78f), Color.Transparent),
    )

    /** Fade into the measured dock, keeping the space between glass surfaces dark. */
    fun scrimBottomBrush(pureAmoled: Boolean = false): Brush {
        val canvas = if (pureAmoled) CanvasAmoled else Canvas
        return Brush.verticalGradient(
            0f to canvas.copy(alpha = 0f),
            .22f to canvas.copy(alpha = .86f),
            .55f to canvas.copy(alpha = .96f),
            1f to canvas,
        )
    }

    /** Concentric corner contract: R_outer = R_inner + padding. */
    fun concentricCorner(inner: Dp, padding: Dp): Dp = inner + padding

    /**
     * OKLCH ambient-bloom clamp (DESIGN.md §2.3): extreme cover colours
     * (near-black/white, neon) fall back to the canvas colour; otherwise
     * chroma is capped and lightness is pulled into the 0.14..0.22 band so
     * the bloom stays a wash, never a competing surface.
     */
    fun clampBloomColor(seed: Color): Color {
        val (l, c, h) = srgbToOklch(seed)
        if (c < 0.04 || l > 0.88 || l < 0.06) return Canvas
        return oklchToSrgb(l.coerceIn(0.14f, 0.22f), minOf(c, 0.09f), h)
    }

    internal fun srgbToOklch(color: Color): Triple<Float, Float, Float> {
        fun lin(v: Float) = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
        val r = lin(color.red); val g = lin(color.green); val b = lin(color.blue)
        val l = 0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b
        val m = 0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b
        val s = 0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b
        val l_ = cbrt(l); val m_ = cbrt(m); val s_ = cbrt(s)
        val L = 0.2104542553f * l_ + 0.7936177850f * m_ - 0.0040720468f * s_
        val a = 1.9779984951f * l_ - 2.4285922050f * m_ + 0.4505937099f * s_
        val bq = 0.0259040371f * l_ + 0.7827717662f * m_ - 0.8086757660f * s_
        val C = kotlin.math.hypot(a, bq)
        val H = if (C < 1e-6f) 0f else Math.toDegrees(kotlin.math.atan2(bq, a).toDouble()).toFloat()
        return Triple(L, C, if (H < 0) H + 360f else H)
    }

    internal fun oklchToSrgb(l: Float, c: Float, hDegrees: Float): Color {
        val h = Math.toRadians(hDegrees.toDouble())
        val a = c * cos(h).toFloat(); val bq = c * sin(h).toFloat()
        val l_ = l + 0.3963377774f * a + 0.2158037573f * bq
        val m_ = l - 0.1055613458f * a - 0.0638541728f * bq
        val s_ = l - 0.0894841775f * a - 1.2914855480f * bq
        val l3 = l_.pow(3); val m3 = m_.pow(3); val s3 = s_.pow(3)
        fun gam(v: Float) = if (v <= 0.0031308f) 12.92f * v else 1.055f * v.pow(1f / 2.4f) - 0.055f
        val r = gam(+4.0767416621f * l3 - 3.3077115913f * m3 + 0.2309699292f * s3)
        val g = gam(-1.2684380046f * l3 + 2.6097574011f * m3 - 0.3413193965f * s3)
        val b = gam(-0.0041960863f * l3 - 0.7034186147f * m3 + 1.7076147010f * s3)
        return Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)
    }
}
