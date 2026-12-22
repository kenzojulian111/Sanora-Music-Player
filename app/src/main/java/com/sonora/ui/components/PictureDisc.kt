package com.sonora.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import com.sonora.ui.CoverBitmap
import com.sonora.ui.theme.LocalReducedEffects

private val discCache = android.util.LruCache<DiscTexture, ImageBitmap>(2)

private data class DiscTexture(val edge: Int, val density: Float) {
    fun render(): ImageBitmap {
        val disc = ImageBitmap(edge, edge)
        val bounds = Size(edge.toFloat(), edge.toFloat())
        CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(disc), bounds) {
            val radius = edge / 2f
            drawCircle(Color.Black.copy(alpha = .22f), style = Stroke(edge * .009f))
            drawCircle(Color.White.copy(alpha = .20f), style = Stroke(edge * .0025f))
            for (g in 1..20) {
                drawCircle(
                    if (g % 2 == 0) Color.White.copy(alpha = .16f) else Color.White.copy(alpha = .07f),
                    radius = radius * (.19f + g * .035f),
                    style = Stroke(if (g % 4 == 0) 2.dp.toPx() else 1.dp.toPx()),
                )
            }
        }
        disc.prepareToDraw()
        discCache.put(this, disc)
        return disc
    }
}

/**
 * Shared Picture Disc: album artwork filling the entire circle, rotating
 * inside `graphicsLayer { rotationZ }`, with cached stationary grooves +
 * iridescent sheen overlay, a soft ambient drop shadow behind, and a crisp
 * double rim (glossy dark bevel + thin specular/gold stroke). Reused by both
 * NowPlaying Vinyl mode and the lockscreen DISC player so both render the
 * exact same disc.
 */
@Composable
fun PictureDisc(
    cover: Bitmap?,
    playing: Boolean,
    progress: () -> Float = { 0f },
    modifier: Modifier = Modifier,
    diameterDp: Dp = 260.dp,
) {
    val reduced = LocalReducedEffects.current
    val density = LocalDensity.current
    val diameter = with(density) { diameterDp.toPx() }
    val radius = diameter / 2f
    val center = Offset(radius, radius)

    val speed = animateFloatAsState(if (playing && !reduced) 1f else 0f,
        if (reduced) tween(0) else spring(dampingRatio = 0.72f, stiffness = 260f), label = "picture disc speed")
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, speed.value, reduced) {
        if (playing && !reduced) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                val dt = (now - previous) / 1_000_000_000f
                angle = (angle + 45f * dt * speed.value) % 360f
                previous = now
            }
        }
    }

    val texture = DiscTexture(diameter.coerceIn(1f, 1024f).toInt(), density.density)
    val disc by produceState<ImageBitmap?>(discCache.get(texture), texture) {
        value = discCache.get(texture) ?: texture.render()
    }

    Box(modifier.requiredSize(diameterDp).clip(CircleShape), contentAlignment = Alignment.Center) {
        // Soft ambient drop shadow directly behind the disc so it floats above
        // the backdrop with zero harsh ring cutoff.
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color.Black.copy(alpha = 0.50f), Color.Transparent),
                    center = center + Offset(0f, radius * 0.09f),
                    radius = radius * 1.10f,
                ),
                radius = radius * 1.10f,
                center = center + Offset(0f, radius * 0.09f),
            )
        }
        // Cached stationary grooves + outer rim (the "disc face").
        disc?.let { Image(it, null, Modifier.fillMaxSize()) }
            ?: Canvas(Modifier.fillMaxSize()) { drawCircle(Color(0xFF111113)) }
        // Diagonal iridescent rainbow / white specular sheen (stationary) +
        // crisp outer stroke / rim bevel drawn on top of the disc face.
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                Brush.linearGradient(
                    0f to Color(0xFF7CE6FF).copy(alpha = 0.055f),
                    0.34f to Color.Transparent,
                    0.68f to Color(0xFFE3C57E).copy(alpha = 0.045f),
                    1f to Color(0xFFB68BFF).copy(alpha = 0.055f),
                    start = Offset(diameter * 0.08f, diameter * 0.12f),
                    end = Offset(diameter * 0.92f, diameter * 0.88f),
                ),
            )
            // Crisp outer stroke / rim bevel: thin specular highlight + champagne gold accent.
            drawCircle(Color.White.copy(alpha = 0.35f), radius = radius * 0.985f, center = center,
                style = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(Color(0xFFE3C57E).copy(alpha = 0.40f), radius = radius * 0.97f, center = center,
                style = Stroke(2.0.dp.toPx(), cap = StrokeCap.Round))
        }
        // Album artwork filling the entire circle, rotating with inertia.
        Box(Modifier.fillMaxSize()
            .graphicsLayer { rotationZ = angle; shape = CircleShape; clip = true }
            .clip(CircleShape)) {
            if (cover != null) CoverBitmap(cover, Modifier.fillMaxSize(), 0.dp)
        }
    }
}
