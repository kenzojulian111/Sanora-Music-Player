package com.sonora.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.sonora.ui.nowplaying.PlayerCover
import com.sonora.ui.nowplaying.drawGrooves
import com.sonora.ui.nowplaying.platterAngle
import com.sonora.ui.nowplaying.rememberPlaybackVisible
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.MotionTokens
import com.sonora.ui.theme.SonoraAccent
import com.sonora.ui.theme.SonoraAppMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// One stationary overlay, at most 1 MiB in ARGB_8888. Album art is separate.
private const val TEXTURE_EDGE = 512
private val discCache = android.util.LruCache<DiscTexture, ImageBitmap>(1)

private data class DiscTexture(val edge: Int, val density: Float) {
    fun render(): ImageBitmap {
        val disc = ImageBitmap(edge, edge)
        val bounds = Size(edge.toFloat(), edge.toFloat())
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(disc), bounds) {
            drawGrooves()
            drawCircle(Brush.linearGradient(
                0f to Color(0xFF7CE6FF).copy(alpha = .055f),
                .34f to Color.Transparent,
                .68f to SonoraAccent.copy(alpha = .045f),
                1f to Color(0xFFB68BFF).copy(alpha = .055f),
                start = Offset(edge * .08f, edge * .12f),
                end = Offset(edge * .92f, edge * .88f),
            ))
        }
        disc.prepareToDraw()
        discCache.put(this, disc)
        return disc
    }
}

/** Right-cropped Vinyl face without the deck’s tonearm or touch controls. */
@Composable
internal fun PictureDisc(
    cover: Bitmap?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    diameterDp: Dp = 260.dp,
) {
    val reduced = LocalReducedEffects.current
    val density = LocalDensity.current
    val angle = remember { mutableFloatStateOf(0f) }
    // A visible keyguard can remain STARTED. Older Android releases and the
    // adaptive graphics fallback still support a simple layer transform.
    if (rememberPlaybackVisible() && !SonoraAppMotion.systemAnimationsDisabled) {
        val speed = animateFloatAsState(
            if (playing) 1f else 0f,
            if (reduced) tween(0) else if (playing) MotionTokens.PlatterStart
            else tween(420, easing = LinearOutSlowInEasing), // no reverse spring on pause
            label = "picture disc speed",
        )
        val spinning by remember { derivedStateOf(structuralEqualityPolicy()) { speed.value > 0f } }
        if (spinning) LaunchedEffect(Unit) {
            var previous = withFrameNanos { it }
            val advance: (Long) -> Unit = { now ->
                angle.floatValue = platterAngle(angle.floatValue, now - previous, speed.value)
                previous = now
            }
            while (true) withFrameNanos(advance)
        }
    }

    // The display diameter can change during lyric transitions. Reuse a fixed
    // texture instead of rebuilding it for each intermediate measured size.
    val texture = remember(density.density) {
        val edge = with(density) { 360.dp.roundToPx().coerceIn(1, TEXTURE_EDGE) }
        DiscTexture(edge, edge / 360f)
    }
    val cached = remember(texture) { discCache.get(texture) }
    val disc by produceState<ImageBitmap?>(cached, texture) {
        value = discCache.get(texture) ?: withContext(Dispatchers.Default) { texture.render() }
    }
    // Keep the shadow outside the rotating circle's clip and the bevel above the art.
    Box(modifier.requiredSize(diameterDp).drawWithCache {
        val radius = size.minDimension / 2f
        val center = Offset(radius, radius)
        val offset = center + Offset(-radius * .045f, radius * .065f)
        val shadow = Brush.radialGradient(
            0f to Color.Black.copy(.5f), .78f to Color.Black.copy(.5f), 1f to Color.Transparent,
            center = offset, radius = radius * 1.13f,
        )
        val bevel = Stroke(2.25.dp.toPx())
        val rim = Stroke(1.2.dp.toPx())
        val gloss = Brush.verticalGradient(listOf(Color.White.copy(.35f), SonoraAccent.copy(.40f)))
        onDrawWithContent {
            drawCircle(shadow, radius * 1.13f, offset)
            drawContent()
            drawCircle(Color.Black.copy(.58f), radius - bevel.width / 2, style = bevel)
            drawCircle(gloss, radius - rim.width / 2, style = rim)
        }
    }, contentAlignment = Alignment.Center) {
        PlayerCover(cover, Modifier.fillMaxSize().graphicsLayer {
            rotationZ = angle.floatValue
            shape = CircleShape
            clip = true
        })
        disc?.let { Image(it, null, Modifier.fillMaxSize()) }
    }
}
