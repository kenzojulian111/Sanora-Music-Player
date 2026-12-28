package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.scale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.sonora.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class PlayerArtwork(
    val palette: ArtworkPalette = ArtworkPalette.Neutral,
    val wash: Bitmap? = null,
    /** Average relative luminance of the wash's bottom third (0..1), for the adaptive bottom scrim. */
    val bottomLuminance: Float = 0f,
    /** Average relative luminance of the wash's top 15% strip (0..1); drives the adaptive top scrim. */
    val topLuminance: Float = 0f,
) {
    companion object {
        private val cache = android.util.LruCache<Int, PlayerArtwork>(3)
        fun from(cover: Bitmap): PlayerArtwork {
            val generation = cover.generationId
            return cache.get(generation) ?: sample(cover).also { cache.put(generation, it) }
        }

        fun paletteFor(cover: Bitmap): ArtworkPalette =
            cache.get(cover.generationId)?.palette ?: samplePalette(cover) ?: ArtworkPalette.Neutral

        private fun samplePalette(cover: Bitmap): ArtworkPalette? {
            // Vote by hue so opposite colours on a cover don't average to grey.
            val sample = cover.scale(32, 32)
            val pixels = IntArray(32 * 32)
            sample.getPixels(pixels, 0, 32, 0, 0, 32, 32)
            val hsl = FloatArray(3)
            val votes = FloatArray(24)
            for (pixel in pixels) {
                ColorUtils.colorToHSL(pixel, hsl)
                if ((pixel ushr 24) >= 128 && hsl[2] in 0.08f..0.92f) {
                    val bin = (hsl[0] / 15f).roundToInt() % votes.size
                    votes[bin] += hsl[1] * (1f - kotlin.math.abs(2f * hsl[2] - 1f))
                }
            }
            val hue = votes.indices.maxBy { votes[it] }
            if (votes[hue] < 5f) return null
            val seed = ColorUtils.HSLToColor(floatArrayOf(hue * 15f, .72f, .5f))
            return ArtworkPalette.from(Color(seed))
        }

        private fun sample(cover: Bitmap): PlayerArtwork {
            val palette = samplePalette(cover) ?: return PlayerArtwork()
            // Full-bleed backdrop wash: 96px downscale + two separable box-blur
            // passes (off the main thread via the caller's dispatcher), cached
            // per track by generationId above. Upscaled 1.25x at draw time so
            // edges never clamp to a flat colour.
            val washSize = ARTWORK_WASH_SIZE
            val washPixels = blurredArtworkPixels(cover)
            val wash = Bitmap.createBitmap(washPixels, washSize, washSize, android.graphics.Bitmap.Config.ARGB_8888)
            var lumSum = 0.0; var lumCount = 0
            for (y in washSize * 2 / 3 until washSize) for (x in 0 until washSize) {
                val px = washPixels[y * washSize + x]
                lumSum += 0.2126 * ((px shr 16) and 0xFF) + 0.7152 * ((px shr 8) and 0xFF) + 0.0722 * (px and 0xFF)
                lumCount++
            }
            val bottomLuminance = if (lumCount > 0) (lumSum / lumCount / 255.0).toFloat() else 0f
            var topSum = 0.0; var topCount = 0
            for (y in 0 until (washSize * 15 / 100).coerceAtLeast(1)) for (x in 0 until washSize) {
                val px = washPixels[y * washSize + x]
                topSum += 0.2126 * ((px shr 16) and 0xFF) + 0.7152 * ((px shr 8) and 0xFF) + 0.0722 * (px and 0xFF)
                topCount++
            }
            val topLuminance = if (topCount > 0) (topSum / topCount / 255.0).toFloat() else 0f
            return PlayerArtwork(palette, wash, bottomLuminance, topLuminance)
        }
    }
}

internal const val ARTWORK_WASH_SIZE = 96
internal const val ARTWORK_BLUR_RADIUS = 6

internal fun blurredArtworkPixels(cover: Bitmap): IntArray {
    val size = ARTWORK_WASH_SIZE
    val pixels = IntArray(size * size)
    cover.scale(size, size).getPixels(pixels, 0, size, 0, 0, size, size)
    repeat(2) { boxBlur(pixels, size, size, ARTWORK_BLUR_RADIUS) }
    return pixels
}

/** Separable box blur, two passes handled by the caller. O(w*h) per pass. */
internal fun boxBlur(pixels: IntArray, w: Int, h: Int, radius: Int) {
    val tmp = IntArray(pixels.size)
    val div = (radius * 2 + 1).toFloat()
    for (y in 0 until h) {
        var rSum = 0f; var gSum = 0f; var bSum = 0f; var aSum = 0f
        for (x in -radius..radius) {
            val cx = x.coerceIn(0, w - 1); val p = pixels[y * w + cx]
            aSum += (p ushr 24) and 0xFF; rSum += (p shr 16) and 0xFF; gSum += (p shr 8) and 0xFF; bSum += p and 0xFF
        }
        for (x in 0 until w) {
            val i = y * w + x
            tmp[i] = ((aSum / div).toInt() shl 24) or ((rSum / div).toInt() shl 16) or ((gSum / div).toInt() shl 8) or (bSum / div).toInt()
            val outP = pixels[y * w + (x - radius).coerceIn(0, w - 1)]
            val inP = pixels[y * w + (x + radius + 1).coerceIn(0, w - 1)]
            aSum += ((inP ushr 24) and 0xFF) - ((outP ushr 24) and 0xFF)
            rSum += ((inP shr 16) and 0xFF) - ((outP shr 16) and 0xFF)
            gSum += ((inP shr 8) and 0xFF) - ((outP shr 8) and 0xFF)
            bSum += (inP and 0xFF) - (outP and 0xFF)
        }
    }
    for (x in 0 until w) {
        var rSum = 0f; var gSum = 0f; var bSum = 0f; var aSum = 0f
        for (y in -radius..radius) {
            val cy = y.coerceIn(0, h - 1); val p = tmp[cy * w + x]
            aSum += (p ushr 24) and 0xFF; rSum += (p shr 16) and 0xFF; gSum += (p shr 8) and 0xFF; bSum += p and 0xFF
        }
        for (y in 0 until h) {
            val i = y * w + x
            pixels[i] = ((aSum / div).toInt() shl 24) or ((rSum / div).toInt() shl 16) or ((gSum / div).toInt() shl 8) or (bSum / div).toInt()
            val outP = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
            val inP = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
            aSum += ((inP ushr 24) and 0xFF) - ((outP ushr 24) and 0xFF)
            rSum += ((inP shr 16) and 0xFF) - ((outP shr 16) and 0xFF)
            gSum += ((inP shr 8) and 0xFF) - ((outP shr 8) and 0xFF)
            bSum += (inP and 0xFF) - (outP and 0xFF)
        }
    }
}

/**
 * Shared 96px pre-blurred artwork for detail/carousel headers. Runs the same
 * [PlayerArtwork.from] sampling on a background dispatcher (never a live
 * full-resolution blur), keyed by the source bitmap in produceState, and
 * stays null while reduced effects are on or no artwork exists.
 */
@Composable
internal fun rememberAmbientArtwork(cover: Bitmap?): PlayerArtwork? {
    // The wash is the sampling source for glass chrome: without it the
    // backdrop layer records plain black and every glass button renders
    // flat black. A Performance downgrade must not remove it; only true
    // reduced motion does.
    val reduced = rememberReduceMotionEnabled()
    val art by produceState<PlayerArtwork?>(null, cover, reduced) {
        value = if (reduced || cover == null) null
            else withContext(Dispatchers.Default) { PlayerArtwork.from(cover) }
    }
    return art
}

/** Blurred wash layer for headers: overscaled crop, gentle saturation push, crossfade on change. */
@Composable
internal fun AmbientArtworkWash(artwork: PlayerArtwork?, modifier: Modifier = Modifier, alpha: Float = .45f, scale: Float = 1.3f) {
    val saturation = remember { androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1.3f) } }
    Crossfade(artwork, modifier, tween(motionDuration(SonoraMotion.Ambient, rememberReduceMotionEnabled())), label = "ambient artwork wash") { art ->
        art?.wash?.let { wash ->
            Image(
                wash.asImageBitmap(), null,
                Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale },
                alpha = alpha, contentScale = ContentScale.Crop,
                colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(saturation),
            )
        }
    }
}

@Composable
internal fun PlayerBackdrop(artwork: PlayerArtwork, modifier: Modifier = Modifier, portraitPoster: Boolean = false, lyrics: Boolean = false, drift: (() -> Float)? = null) {
    val reduced = rememberReduceMotionEnabled()
    // Layer 0: full-bleed blurred artwork over the canvas colour. No opaque
    // dominant-colour fill anywhere: controls sit directly on the wash.
    Crossfade(artwork, modifier.background(com.sonora.ui.theme.SonoraTokens.Canvas),
        tween(motionDuration(SonoraMotion.Ambient, reduced)), label = "artwork backdrop") { art ->
        Box(Modifier.fillMaxSize()) {
            art.wash?.let {
                val wash = Modifier.matchParentSize()
                Image(
                    it.asImageBitmap(), null,
                    if (drift == null || reduced) wash.graphicsLayer {
                        scaleX = 1.25f; scaleY = 1.25f
                    } else wash.graphicsLayer {
                        val phase = drift()
                        scaleX = 1.25f * 1.06f
                        scaleY = scaleX
                        translationX = size.width * .025f * phase
                        translationY = -size.height * .014f * phase
                    },
                    contentScale = ContentScale.Crop,
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                        androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(1.35f) },
                    ),
                )
            }
            if (lyrics) return@Box // QueueCanvas owns the full-height lyrics scrim.
            // Ultra-light adaptive top scrim: only when the artwork's top
            // strip is very bright; never a permanent dark band.
            val topAlpha = if (art.topLuminance > .65f) ((art.topLuminance - .65f) / .35f * .16f).coerceIn(0f, .16f) else 0f
            if (topAlpha > 0f) Box(
                Modifier.align(androidx.compose.ui.Alignment.TopCenter).fillMaxWidth()
                    .height(88.dp)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = topAlpha), Color.Transparent))),
            )
            // Draw below inset-aware controls, all the way to the physical bottom edge.
            val bottomAlpha = if (portraitPoster) .13f else .10f + .20f * ((art.bottomLuminance - .35f) / .65f).coerceIn(0f, 1f)
            val bottom = androidx.compose.runtime.remember(bottomAlpha) {
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    .24f to Color.Black.copy(alpha = bottomAlpha * .14f),
                    .55f to Color.Black.copy(alpha = bottomAlpha * .56f),
                    .83f to Color.Black.copy(alpha = bottomAlpha * .92f),
                    1f to Color.Black.copy(alpha = bottomAlpha),
                )
            }
            Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth()
                .fillMaxHeight(if (portraitPoster) .52f else .38f).background(bottom))
        }
    }
}
