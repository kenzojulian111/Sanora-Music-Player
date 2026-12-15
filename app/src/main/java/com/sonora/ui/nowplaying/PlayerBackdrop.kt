package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import com.sonora.ui.theme.*

internal data class PlayerArtwork(val palette: ArtworkPalette = ArtworkPalette.Neutral, val wash: Bitmap? = null) {
    companion object {
        private val cache = android.util.LruCache<Int, PlayerArtwork>(24)
        fun from(cover: Bitmap): PlayerArtwork {
            val generation = cover.generationId
            return cache.get(generation) ?: sample(cover).also { cache.put(generation, it) }
        }

        private fun sample(cover: Bitmap): PlayerArtwork {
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
            if (votes[hue] < 5f) return PlayerArtwork()
            val seed = ColorUtils.HSLToColor(floatArrayOf(hue * 15f, .72f, .5f))
            // A bilinearly enlarged colour map also works on devices without RenderEffect.
            return PlayerArtwork(ArtworkPalette.from(Color(seed)), sample.scale(5, 5))
        }
    }
}

@Composable
internal fun PlayerBackdrop(artwork: PlayerArtwork, modifier: Modifier = Modifier, drift: (() -> Float)? = null) {
    if (LocalReducedEffects.current) {
        Box(modifier.background(artwork.palette.surface))
        return
    }
    Crossfade(artwork, modifier.background(ArtworkPalette.Neutral.surface), tween(GlassTokens.tintMillis), label = "artwork tint") { art ->
        val palette = art.palette
        Box(Modifier.fillMaxSize().drawWithCache {
            val veil = Brush.verticalGradient(
                0f to palette.surface.copy(alpha = .66f),
                .46f to palette.container.copy(alpha = .85f),
                1f to palette.surface,
            )
            onDrawWithContent {
                drawRect(palette.surface)
                drawContent()
                if (art.wash != null) drawRect(veil)
            }
        }) {
            art.wash?.let {
                val wash = Modifier.matchParentSize()
                Image(it.asImageBitmap(), null, if (drift == null) wash else wash.graphicsLayer {
                    val phase = drift()
                    scaleX = 1.06f
                    scaleY = scaleX
                    translationX = size.width * .025f * phase
                    translationY = -size.height * .014f * phase
                }, contentScale = ContentScale.Crop)
            }
        }
    }
}
