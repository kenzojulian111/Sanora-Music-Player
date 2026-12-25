package com.sonora.ui.nowplaying

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// LRC has no line end. Only show a countdown after a long pause or an explicit blank.
@Composable internal fun Interlude(color: Color, progress: () -> Float) {
    Spacer(Modifier.size(70.dp, 38.dp).drawWithCache {
        val radius = 14.dp.toPx()
        val centers = List(3) { Offset((14 + it * 21).dp.toPx(), size.height / 2) }
        val glows = centers.map { Brush.radialGradient(listOf(color.copy(alpha=.45f), Color.Transparent), it, radius) }
        onDrawBehind {
            val step = progress() * 3f
            repeat(3) { index ->
                val fraction = (step - index).coerceIn(0f, 1f)
                val fill = fraction * fraction * (3f - 2f * fraction)
                drawCircle(glows[index], radius, centers[index], alpha = fill)
                drawCircle(color.copy(alpha=.3f + .7f * fill), (4f + fill * 2f).dp.toPx(), centers[index])
            }
        }
    })
}
