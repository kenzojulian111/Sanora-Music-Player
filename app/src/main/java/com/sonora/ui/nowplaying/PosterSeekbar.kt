package com.sonora.ui.nowplaying

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.util.lerp
import com.sonora.ui.time

internal fun Modifier.textEdgeFade() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val horizontal = Brush.horizontalGradient(
        0f to Color.Black, .84f to Color.Black, 1f to Color.Transparent,
        startX = 0f, endX = size.width,
    )
    val vertical = Brush.verticalGradient(
        0f to Color.Transparent, .12f to Color.Black, .88f to Color.Black, 1f to Color.Transparent,
        startY = 0f, endY = size.height,
    )
    onDrawWithContent {
        drawContent()
        drawRect(horizontal, blendMode = BlendMode.DstIn)
        drawRect(vertical, blendMode = BlendMode.DstIn)
    }
}

internal fun Modifier.textRightEdgeFade() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val width = minOf(size.width * .16f, 28.dp.toPx())
    val mask = Brush.horizontalGradient(
        0f to Color.Black, (size.width - width) / size.width.coerceAtLeast(1f) to Color.Black, 1f to Color.Transparent,
        startX = 0f, endX = size.width,
    )
    onDrawWithContent { drawContent(); drawRect(mask, blendMode = BlendMode.DstIn) }
}


@Composable
internal fun PosterCurvedSeekbar(
    id: String?, durationMs: Long, position: () -> Long, onSeek: (Long) -> Unit, modifier: Modifier,
    seamPath: androidx.compose.ui.graphics.Path, wide: Boolean,
) {
    val measure = remember(seamPath) { androidx.compose.ui.graphics.PathMeasure().apply { setPath(seamPath, false) } }
    val pathLength = measure.length
    // The control and its labels follow the same curve, including near its steep right end.
    fun curveY(x: Float): Float {
        if (pathLength <= 0f) return 0f
        var lo = 0f
        var hi = pathLength
        repeat(16) {
            val mid = (lo + hi) / 2f
            if (measure.getPosition(mid).x < x) lo = mid else hi = mid
        }
        return measure.getPosition((lo + hi) / 2f).y
    }
    val seek by rememberUpdatedState(onSeek)
    var preview by remember(id, durationMs) { mutableStateOf<Long?>(null) }
    val dragging by remember(id, durationMs) { derivedStateOf { preview != null } }
    val pressure by rememberScrubPressure(dragging)
    val shown = remember(position, id, durationMs) {
        derivedStateOf { (preview ?: position()).coerceIn(0, durationMs.coerceAtLeast(0)) }
    }
    BoxWithConstraints(modifier.semantics { contentDescription = "Curved playback position" }
        .pointerInput(id, durationMs, seamPath) {
            if (durationMs <= 0L) return@pointerInput
            val width = size.width.coerceAtLeast(1)
            val band = 22.dp.toPx()
            fun target(x: Float) = ((x.toDouble() / width).coerceIn(0.0, 1.0) * durationMs).toLong()
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                if (kotlin.math.abs(down.position.y - curveY(down.position.x)) > band) return@awaitEachGesture
                try {
                    var committed = false
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            // Tap (no significant move): seek straight to the tap.
                            if (!committed) {
                                change.consume()
                                seek(target(change.position.x))
                            }
                            break
                        }
                        val delta = change.position - down.position
                        if (!committed) {
                            if (delta.getDistance() < viewConfiguration.touchSlop) continue
                            if (kotlin.math.abs(delta.y) > kotlin.math.abs(delta.x)) break
                            committed = true
                        }
                        change.consume()
                        // Commit on every move PAST slop so the playhead (and
                        // the lyrics clock following the same lambda) track
                        // the finger live; a single release-commit left the
                        // slider previewing a position the engine (and lyrics)
                        // never adopted when the panel consumed mid-drag.
                        preview = target(change.position.x)
                        seek(preview!!)
                    }
                } finally { preview = null }
            }
        }) {
        Spacer(Modifier.matchParentSize().clipToBounds().drawWithCache {
            val played = androidx.compose.ui.graphics.Path()
            val trackStroke = Stroke(lerp(2.5.dp.toPx(), 5.dp.toPx(), pressure), cap = StrokeCap.Round)
            val fillStroke = Stroke(lerp(3.dp.toPx(), 6.dp.toPx(), pressure), cap = StrokeCap.Round)
            val radius = lerp(2.dp.toPx(), 6.dp.toPx(), pressure)
            onDrawBehind {
                val fraction = shown.value.toFloat() / durationMs.coerceAtLeast(1L)
                drawPath(seamPath, Color.White.copy(alpha = .34f), style = trackStroke)
                played.reset()
                measure.getSegment(0f, pathLength * fraction, played, true)
                drawPath(played, Color.White, style = fillStroke)
                if (pathLength > 0f && durationMs > 0L) drawCircle(Color.White, radius, measure.getPosition(pathLength * fraction))
            }
        })
        val density = LocalDensity.current
        val leftY = remember(measure, density) { curveY(with(density) { 16.dp.toPx() }) }
        val rightY = remember(measure, density, maxWidth) { curveY(with(density) { (maxWidth - 12.dp).toPx() }) }
        fun Modifier.aboveOrBelow(y: Float) = layout { measurable, constraints ->
            val label = measurable.measure(constraints)
            val top = if (wide) y.toInt() - 8.dp.roundToPx() - label.height else y.toInt() + 8.dp.roundToPx()
            layout(label.width, label.height) { label.place(0, top) }
        }
        val elapsed by remember(shown) { derivedStateOf { shown.value / 1000L } }
        val remaining by remember(shown) { derivedStateOf { (durationMs - shown.value).coerceAtLeast(0) / 1000L } }
        val style = MaterialTheme.typography.labelMedium.copy(shadow = Shadow(Color.Black.copy(alpha = .7f), Offset(0f, 2f), 8f))
        Text(time(elapsed * 1000), Modifier.padding(start = 16.dp).aboveOrBelow(leftY), color = Color.White.copy(.95f), style = style)
        Text("-" + time(remaining * 1000), Modifier.align(Alignment.TopEnd).padding(end = 12.dp).aboveOrBelow(rightY), color = Color.White.copy(.95f), style = style)
    }
}

