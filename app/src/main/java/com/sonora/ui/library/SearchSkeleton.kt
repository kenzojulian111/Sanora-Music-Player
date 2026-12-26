package com.sonora.ui.library

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.sonora.ui.theme.SonoraAppMotion

@Composable
internal fun SearchSkeleton(active: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
    val phase = if (active && lifecycle.isAtLeast(Lifecycle.State.RESUMED) && !SonoraAppMotion.systemAnimationsDisabled) {
        rememberInfiniteTransition(label = "Search").animateFloat(
            -0.45f, 1.45f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "Highlight",
        )
    } else null
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(320.dp).semantics {
        contentDescription = "Loading YouTube Music"
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    }) {
        val center = (phase?.value ?: -1f) * size.width
        val base = Color(0xFF141416)
        val brush = Brush.horizontalGradient(listOf(base, Color(0xFF2D2D30), base), center - size.width * .42f, center + size.width * .42f)
        val left = 60.dp.toPx()
        val width = (size.width - left).coerceAtLeast(0f)
        repeat(5) { i ->
            val y = (i * 64 + 32).dp.toPx()
            drawRoundRect(brush, Offset(0f, y - 24.dp.toPx()), Size(48.dp.toPx(), 48.dp.toPx()), CornerRadius(10.dp.toPx()))
            drawRoundRect(brush, Offset(left, y - 14.dp.toPx()), Size(width * (.70f - i % 3 * .05f), 12.dp.toPx()), CornerRadius(6.dp.toPx()))
            drawRoundRect(brush, Offset(left, y + 5.dp.toPx()), Size(width * (.39f + i % 2 * .06f), 9.dp.toPx()), CornerRadius(5.dp.toPx()))
            drawCircle(brush, 9.dp.toPx(), Offset(size.width - 18.dp.toPx(), y))
        }
    }
}
