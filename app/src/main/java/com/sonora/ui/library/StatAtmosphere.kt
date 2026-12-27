package com.sonora.ui.library

import android.graphics.Bitmap
import com.sonora.data.Track
import android.util.LruCache
import androidx.compose.ui.graphics.*
import com.sonora.ui.nowplaying.ARTWORK_BLUR_RADIUS
import com.sonora.ui.nowplaying.ARTWORK_WASH_SIZE
import com.sonora.ui.nowplaying.PlayerArtwork
import com.sonora.ui.nowplaying.blurredArtworkPixels
import kotlin.math.pow

internal const val WASH_ALPHA = .44f
internal const val GLOW_ALPHA = .40f
internal const val SCRIM_LIGHT = .58f
internal const val SCRIM_DARK = .82f
internal val ObsidianBase = Color(0xff141416)

// WCAG relative luminance. Table lookup keeps the per-pixel pass inexpensive.
private val linear = FloatArray(256) {
    val c = it / 255f
    if (c <= .04045f) c / 12.92f else ((c + .055f) / 1.055f).pow(2.4f)
}

internal fun statLuminance(rgb: Int) = .2126f * linear[rgb shr 16 and 255] +
    .7152f * linear[rgb shr 8 and 255] + .0722f * linear[rgb and 255]

// Scale all three channels together to preserve hue when limiting highlights.
private fun tone(pixel: Int, saturation: Float, limit: Float, peak: Int? = null): Int {
    val r = pixel shr 16 and 255
    val g = pixel shr 8 and 255
    val b = pixel and 255
    val grey = .2126f * r + .7152f * g + .0722f * b
    fun channel(c: Int) = (grey + (c - grey) * saturation).coerceAtLeast(0f)
    val red = channel(r)
    val green = channel(g)
    val blue = channel(b)
    val max = maxOf(red, green, blue, 1f)
    var high = if (peak == null) minOf(1f, 255f / max) else peak / max
    fun pack(k: Float) = (pixel and -0x1000000) or ((red * k).toInt() shl 16) or
        ((green * k).toInt() shl 8) or (blue * k).toInt()
    val full = pack(high)
    if (statLuminance(full) <= limit) return full
    var low = 0f
    repeat(8) {
        val mid = (low + high) / 2f
        if (statLuminance(pack(mid)) <= limit) low = mid else high = mid
    }
    return pack(low)
}

internal fun tintedBaseColor(seed: Int) = tone(seed, 1.22f, .015f, 37)
internal fun vibrantAccent(seed: Int) = tone(seed, 1.65f, .27f, 255)
internal fun washPixel(pixel: Int) = tone(pixel, 1.33f, .245f)

internal class StatAtmosphere(val base: Color, val accent: Color, val wash: ImageBitmap)

internal data class StatArtKey(val uri: String, val version: Long, val radius: Int = ARTWORK_BLUR_RADIUS)

internal fun Track.statArtKey() = StatArtKey(
    artworkUri?.takeIf { it.isNotBlank() } ?: "$uri:$pictureOffset:$pictureLength", modified,
)

internal object StatArtworkCache {
    private val cache = LruCache<StatArtKey, StatAtmosphere>(5)

    // Called on Default. The first two cards commonly request the same bitmap together.
    @Synchronized fun prepare(key: StatArtKey, cover: Bitmap): StatAtmosphere {
        cache.get(key)?.let { return it }
        val art = PlayerArtwork.from(cover)
        val size = ARTWORK_WASH_SIZE
        // PlayerArtwork skips neutral or very light covers. Keep their texture here.
        val pixels = art.wash?.let { wash ->
            IntArray(size * size).also { wash.getPixels(it, 0, size, 0, 0, size, size) }
        } ?: blurredArtworkPixels(cover)
        val seed = if (art.wash != null) art.palette.accent.toArgb() else {
            // Recover pastel tints outside the player's lightness range.
            val r = pixels.sumOf { it shr 16 and 255 } / pixels.size
            val g = pixels.sumOf { it shr 8 and 255 } / pixels.size
            val b = pixels.sumOf { it and 255 } / pixels.size
            Color(r, g, b).toArgb()
        }
        for (i in pixels.indices) pixels[i] = washPixel(pixels[i])
        val image = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        return StatAtmosphere(Color(tintedBaseColor(seed)), Color(vibrantAccent(seed)), image.asImageBitmap())
            .also { cache.put(key, it) }
    }
}
