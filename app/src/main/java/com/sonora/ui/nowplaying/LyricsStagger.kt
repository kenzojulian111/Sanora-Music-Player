package com.sonora.ui.nowplaying

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableFloatStateOf

// Use one easing for focus, list travel and the rows that follow it.
internal val lyricGlide = CubicBezierEasing(.41f, 0f, .12f, .99f)
private const val delayPerRow = .06f
private const val trailingRows = 3

internal class LyricsStagger {
    private var anchor = -1
    private var distance = 0f
    private val progress = mutableFloatStateOf(1f)

    fun lagOf(row: Int): Float {
        val t = progress.floatValue
        if (t >= 1f || distance == 0f) return 0f
        val behind = if (distance > 0f) row - anchor else anchor - row
        if (behind <= 0) return 0f
        val delay = behind.coerceAtMost(trailingRows) * delayPerRow
        val delayed = ((t - delay) / (1f - delay)).coerceAtLeast(0f)
        return distance * (lyricGlide.transform(t) - lyricGlide.transform(delayed))
    }

    suspend fun follow(state: LazyListState, index: Int, durationMs: Int, targetOffsetPx: Int = 0) {
        val target = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        val contiguous = anchor >= 0 && kotlin.math.abs(index - anchor) == 1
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
                    moved += scrollBy(travel * lyricGlide.transform(t) - moved)
                    progress.floatValue = t
                }
            } finally {
                progress.floatValue = 1f
            }
        }
    }
}
