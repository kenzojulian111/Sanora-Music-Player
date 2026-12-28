package com.sonora.ui.nowplaying

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import com.sonora.data.LrcParser
import com.sonora.data.LyricLine
import com.sonora.data.effectiveLyricsPositionMs
import com.sonora.ui.theme.SonoraMotion
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

internal const val LYRIC_ANCHOR = .31f
internal const val LYRIC_IDLE_MS = 3_500L
internal const val LYRIC_DEPTH_MS = 380

/** Subscribe to line boundaries only. Karaoke samples its clock separately while drawing. */
internal fun activeLyricIndex(lines: List<LyricLine>, synced: Boolean, positionMs: () -> Long, offsetMs: Long) =
    derivedStateOf(structuralEqualityPolicy()) {
        if (synced) LrcParser.activeIndex(lines, effectiveLyricsPositionMs(positionMs(), offsetMs)) else -1
    }

internal data class LyricDepth(val alpha: Float, val scale: Float, val blurDp: Float)

private val lyricDepths = listOf(
    LyricDepth(1f, 1f, 0f),
    LyricDepth(.53f, .965f, 1.2f),
    LyricDepth(.31f, .94f, 2.6f),
    LyricDepth(.17f, .92f, 4.2f),
)
private val browsingDepth = LyricDepth(.85f, 1f, 0f)
private val unselectedDepth = LyricDepth(.46f, 1f, 0f)

internal fun lyricDepth(
    index: Int, focus: Int, browsing: Boolean, selecting: Boolean, selected: Boolean, blurAllowed: Boolean,
): LyricDepth {
    if (selecting) return if (selected) lyricDepths.first() else unselectedDepth
    if (focus < 0 || focus == index) return lyricDepths.first()
    if (browsing) return browsingDepth
    val depth = lyricDepths[abs(index - focus).coerceAtMost(lyricDepths.lastIndex)]
    return if (blurAllowed) depth else depth.copy(blurDp = 0f)
}

internal fun resumeLyricsAfterIdle(
    synced: Boolean, visible: Boolean, following: Boolean, interacting: Boolean, selecting: Boolean, suspended: Boolean,
) = synced && visible && !following && !interacting && !selecting && !suspended

/** Lazy list offsets include a negative start when the list has leading content padding. */
internal fun lyricTargetOffset(viewportStart: Int, viewportEnd: Int, rowHeight: Int): Float =
    viewportStart + (viewportEnd - viewportStart) * LYRIC_ANCHOR - rowHeight / 2f

internal enum class LyricTravel { None, Snap, Glide }

internal fun lyricTravel(previous: Int, target: Int, deltaPx: Float, reduced: Boolean): LyricTravel = when {
    abs(deltaPx) <= .5f -> LyricTravel.None
    reduced || previous < 0 || abs(previous - target) > 6 -> LyricTravel.Snap
    else -> LyricTravel.Glide
}

/** One cancellable effect owns follow. Observe geometry only, never our own scrolling offset. */
internal class LyricFollower {
    private var previous = -1

    suspend fun follow(state: LazyListState, index: Int, reduced: Boolean) {
        val from = previous
        previous = index
        // A row outside the measured range needs one placement before we know its height.
        if (state.layoutInfo.visibleItemsInfo.none { it.index == index }) state.scrollToItem(index)
        snapshotFlow {
            val info = state.layoutInfo
            info.visibleItemsInfo.firstOrNull { it.index == index }?.let { row ->
                lyricTargetOffset(info.viewportStartOffset, info.viewportEndOffset, row.size)
            }
        }.collectLatest { target ->
            if (target == null) return@collectLatest
            val row = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return@collectLatest
            val delta = row.offset - target
            when (lyricTravel(from, index, delta, reduced)) {
                LyricTravel.None -> Unit
                LyricTravel.Snap -> state.scrollBy(delta)
                LyricTravel.Glide -> state.animateScrollBy(delta,
                    tween(SonoraMotion.Ambient, easing = SonoraMotion.FluidDecelerate))
            }
        }
    }
}
