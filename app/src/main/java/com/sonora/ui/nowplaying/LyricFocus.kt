package com.sonora.ui.nowplaying

import com.sonora.data.LyricLine

/**
 * Transplanted from BitChord-reference `LyricFocus.kt`:
 * Keep every unfinished vocal visible, including overlaps spanning more than two rows.
 */
internal fun activeLyricRows(lines: List<LyricLine>, positionMs: Long): List<Int> {
    val latest = lines.indexOfLast { it.timeMs <= positionMs }
    if (latest < 0) return emptyList()
    return (0..latest).filter { index ->
        val line = lines[index]
        val endMs = line.marks.lastOrNull()?.timeMs ?: (line.timeMs + 6000L)
        index == latest || (line.text.isNotBlank() && line.marks.isNotEmpty() &&
            line.timeMs <= positionMs && positionMs < endMs)
    }
}
