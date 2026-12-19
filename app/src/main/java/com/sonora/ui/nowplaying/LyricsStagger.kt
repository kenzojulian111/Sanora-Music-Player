package com.sonora.ui.nowplaying

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableFloatStateOf

private val glide = CubicBezierEasing(.22f, .64f, .25f, 1f)

internal class LyricsStagger {
    private var anchor = -1
    private var distance = 0f
    private val progress = mutableFloatStateOf(1f)

    fun lagOf(row: Int): Float {
        val t = progress.floatValue
        if (t >= 1f || row <= anchor) return 0f
        val delay = (row - anchor).coerceAtMost(5) * .038f
        val delayed = ((t - delay) / (1f - delay)).coerceAtLeast(0f)
        return distance * (glide.transform(t) - glide.transform(delayed))
    }

    suspend fun follow(state: LazyListState, index: Int, durationMs: Int, targetOffsetPx: Int = 0) {
        val target = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        val contiguous = index == anchor + 1 && anchor >= 0
        anchor = index
        if (target == null) {
            state.scrollToItem(index, scrollOffset = -targetOffsetPx)
            return
        }
        val travel = target.offset - targetOffsetPx
        if (travel == 0) return
        distance = if (contiguous) travel.toFloat() else 0f
        state.scroll {
            var moved = 0f
            try {
                animate(0f, 1f, animationSpec = tween(durationMs, easing = LinearEasing)) { t, _ ->
                    moved += scrollBy(travel * glide.transform(t) - moved)
                    progress.floatValue = t
                }
            } finally {
                progress.floatValue = 1f
            }
        }
    }
}
