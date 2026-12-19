package com.sonora.ui.lockscreen

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.scale
import com.sonora.ui.theme.SonoraTokens
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Colours for the lockscreen overlay, taken from the playing artwork.
 *
 * The cover decides both the hue and whether the lockscreen is light or
 * dark: a bright cover gets a pale wash with dark text, a dark cover gets a
 * deep tint with light text. Text and accent colours are checked against
 * their background so the clock stays legible on any artwork.
 */
internal data class LockscreenPalette(
    val top: Color,
    val middle: Color,
    val bottom: Color,
    val accent: Color,
    val onAccent: Color,
    val text: Color,
    val secondary: Color,
    val glass: Color,
    val border: Color,
    val light: Boolean,
) {
    companion object {
        val Neutral = LockscreenPalette(
            top = Color(0xFF17171C),
            middle = Color(0xFF101014),
            bottom = Color(0xFF070709),
            accent = SonoraTokens.Accent,
            onAccent = Color(0xFF1B170D),
            text = Color(0xFFF5F5F7),
            secondary = Color(0xA6F5F5F7),
            glass = Color(0x1AFFFFFF),
            border = Color(0x2EFFFFFF),
            light = false,
        )

        private val cache = android.util.LruCache<Long, LockscreenPalette>(16)

        fun from(cover: Bitmap): LockscreenPalette {
            val generation = cover.generationId
            // Generation ids track mutations and can overlap between bitmap
            // instances; include object identity so a new song cannot inherit
            // the previous cover's palette.
            val key = (System.identityHashCode(cover).toLong() shl 32) xor (generation.toLong() and 0xffffffffL)
            return cache.get(key) ?: sample(cover).also { cache.put(key, it) }
        }

        private fun sample(cover: Bitmap): LockscreenPalette {
            val edge = 24
            val small = cover.scale(edge, edge)
            val pixels = IntArray(edge * edge)
            small.getPixels(pixels, 0, edge, 0, 0, edge, edge)
            val hsl = FloatArray(3)
            var hueX = 0.0
            var hueY = 0.0
            var saturation = 0.0
            var weight = 0.0
            var luminance = 0.0
            var counted = 0
            for (pixel in pixels) {
                if (pixel ushr 24 < 128) continue
                ColorUtils.colorToHSL(pixel, hsl)
                val w = (0.12f + hsl[1]).toDouble()
                val angle = Math.toRadians(hsl[0].toDouble())
                hueX += cos(angle) * w
                hueY += sin(angle) * w
                saturation += hsl[1] * w
                weight += w
                luminance += ColorUtils.calculateLuminance(pixel)
                counted++
            }
            if (weight <= 0.0 || counted == 0) return Neutral
            val hue = ((Math.toDegrees(atan2(hueY, hueX)) + 360.0) % 360.0).toFloat()
            val sat = (saturation / weight).toFloat().coerceIn(0.22f, 0.78f)
            val light = luminance / counted > 0.52
            return if (light) {
                val text = hslColor(hue, sat * 0.28f, 0.12f)
                val accent = SonoraTokens.Accent
                LockscreenPalette(
                    top = hslColor(hue, sat * 0.50f, 0.94f),
                    middle = hslColor(hue, sat * 0.55f, 0.87f),
                    bottom = hslColor(hue, sat * 0.45f, 0.80f),
                    accent = accent,
                    onAccent = contrastingOn(accent),
                    text = text,
                    secondary = text.copy(alpha = 0.62f),
                    glass = Color.Black.copy(alpha = 0.07f),
                    border = Color.Black.copy(alpha = 0.10f),
                    light = true,
                )
            } else {
                val text = Color(0xFFF7F6FA)
                val accent = SonoraTokens.Accent
                LockscreenPalette(
                    top = hslColor(hue, sat * 0.50f, 0.22f),
                    middle = hslColor(hue, sat * 0.55f, 0.13f),
                    bottom = hslColor(hue, sat * 0.40f, 0.06f),
                    accent = accent,
                    onAccent = contrastingOn(accent),
                    text = text,
                    secondary = text.copy(alpha = 0.66f),
                    glass = Color.White.copy(alpha = 0.09f),
                    border = Color.White.copy(alpha = 0.16f),
                    light = false,
                )
            }
        }

        private fun hslColor(hue: Float, saturation: Float, lightness: Float): Color =
            Color(ColorUtils.HSLToColor(floatArrayOf(hue.coerceIn(0f, 360f), saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))))

        private fun contrastingOn(background: Color): Color {
            val bg = background.toArgb()
            val onWhite = ColorUtils.calculateContrast(android.graphics.Color.WHITE, bg)
            val onBlack = ColorUtils.calculateContrast(android.graphics.Color.BLACK, bg)
            return if (onWhite >= onBlack) Color.White else Color.Black
        }
    }
}
