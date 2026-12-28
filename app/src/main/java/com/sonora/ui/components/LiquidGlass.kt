package com.sonora.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.sonora.ui.glass.LiquidGlassSpec

private fun rimBrush() = Brush.linearGradient(
    0f to Color.White.copy(.72f),
    .19f to Color(0xFF9CD8FF).copy(.42f),
    .44f to Color.White.copy(.12f),
    .67f to Color(0xFFF5CFA0).copy(.38f),
    .83f to Color(0xFFE8B4EC).copy(.26f),
    1f to Color.White.copy(.48f),
)
private fun hairlineBrush() = Brush.linearGradient(
    0f to Color.White.copy(.28f), .48f to Color.White.copy(.045f), 1f to Color.White.copy(.16f),
)

/** Clip the outer stroke at the shape boundary. Inset the second contour concentrically. */
internal fun Modifier.glassRim(shape: RoundedCornerShape) = clip(shape).drawWithCache {
    // A Brush caches one shader size. Sharing across controls would rebuild it on every frame.
    val rim = rimBrush()
    val hairline = hairlineBrush()
    val outer = shape.createOutline(size, layoutDirection, this)
    val edge = Stroke(2f * 1.2.dp.toPx())
    val fine = Stroke(.6.dp.toPx())
    val insetPx = 1.9.dp.toPx()
    fun CornerRadius.inset() = CornerRadius((x - insetPx).coerceAtLeast(0f), (y - insetPx).coerceAtLeast(0f))
    val inner = if (size.minDimension <= insetPx * 2) null else {
        val rr = (outer as? Outline.Rounded)?.roundRect
        Outline.Rounded(RoundRect(
            insetPx, insetPx, size.width - insetPx, size.height - insetPx,
            rr?.topLeftCornerRadius?.inset() ?: CornerRadius.Zero,
            rr?.topRightCornerRadius?.inset() ?: CornerRadius.Zero,
            rr?.bottomRightCornerRadius?.inset() ?: CornerRadius.Zero,
            rr?.bottomLeftCornerRadius?.inset() ?: CornerRadius.Zero,
        ))
    }
    onDrawWithContent {
        drawContent()
        drawOutline(outer, rim, style = edge)
        if (inner != null) drawOutline(inner, hairline, style = fine)
    }
}

/** Shared by live crops, the moving tab lens and the API 26 fallback. */
internal fun Modifier.glassFinish(spec: LiquidGlassSpec, frost: Boolean, ambient: Color) = drawWithCache {
    val tint = Brush.verticalGradient(listOf(spec.tint.copy(spec.obsidianTintTop), spec.tint.copy(spec.obsidianTintBottom)))
    val sheen = Brush.linearGradient(0f to Color.White.copy(spec.sheenAlpha), .52f to Color.Transparent)
    val shade = Brush.linearGradient(
        0f to Color.Black.copy(spec.labelShade + spec.sheenAlpha + .01f), .52f to Color.Black.copy(spec.labelShade),
    )
    // Fallback white point approximates the live color filter, including on a bright image.
    val wash = if (frost) Brush.linearGradient(
        0f to Color.Black.copy(.48f), 1f to ambient.compositeOver(Color.Black).copy(.48f),
    ) else null
    onDrawBehind {
        if (wash != null) drawRect(wash)
        drawRect(tint)
        drawRect(sheen)
        drawRect(shade)
    }
}

