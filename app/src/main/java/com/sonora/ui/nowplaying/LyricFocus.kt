package com.sonora.ui.nowplaying

import com.sonora.data.LyricLine
import com.sonora.data.LrcParser

/** A delayed lyric cue belongs later on the audio timeline. */
internal fun lyricSeekPositionMs(cueMs: Long, offsetMs: Long, durationMs: Long): Long {
    val cue = cueMs.coerceAtLeast(0L)
    val target = if (offsetMs > Long.MAX_VALUE - cue) Long.MAX_VALUE else cue + offsetMs
    return target.coerceIn(0L, if (durationMs > 0L) durationMs else Long.MAX_VALUE)
}

/**
 * Transplanted from BitChord-reference `LyricFocus.kt`:
 * Keep every unfinished vocal visible, including overlaps spanning more than two rows.
 */
internal fun activeLyricRows(lines: List<LyricLine>, positionMs: Long): List<Int> {
    val latest = LrcParser.activeIndex(lines, positionMs)
    if (latest < 0) return emptyList()
    return (0..latest).filter { index ->
        val line = lines[index]
        val endMs = line.marks.lastOrNull()?.timeMs ?: (line.timeMs + 6000L)
        index == latest || (line.text.isNotBlank() && line.marks.isNotEmpty() &&
            line.timeMs <= positionMs && positionMs < endMs)
    }
}
