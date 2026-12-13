package com.sonora.ui.nowplaying

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// LRC has no line end. Only show a countdown after a long pause or an explicit blank.
@Composable internal fun Interlude(progress: Float, color: Color) {
    Canvas(Modifier.size(70.dp, 38.dp)) {
        repeat(3) { index ->
            val fraction = (progress * 3f - index).coerceIn(0f, 1f)
            val fill = fraction * fraction * (3f - 2f * fraction)
            val center = Offset((14 + index * 21).dp.toPx(), size.height / 2)
            val glow = 14.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha=.45f * fill), Color.Transparent), center, glow), glow, center)
            drawCircle(color.copy(alpha=.3f + .7f * fill), (4f + fill * 2f).dp.toPx(), center)
        }
    }
}
