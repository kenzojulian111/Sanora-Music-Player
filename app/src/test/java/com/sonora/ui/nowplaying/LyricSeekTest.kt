package com.sonora.ui.nowplaying

import com.sonora.data.LrcParser
import com.sonora.data.LyricsTiming
import com.sonora.data.effectiveLyricsPositionMs
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricSeekTest {
    @Test fun tappingLineRestoresThatLineAtEitherOffset() {
        val lines = LrcParser.parse("[00:01.00]first\n[00:04.00]second")
        for (delay in listOf(-500L, 500L)) {
            val target = lyricSeekPositionMs(lines[1].timeMs, delay, 90_000L)
            assertEquals(4_000L + delay, target)
            assertEquals(0, LrcParser.activeIndex(lines, effectiveLyricsPositionMs(target - 1, delay)))
            assertEquals(1, LrcParser.activeIndex(lines, effectiveLyricsPositionMs(target, delay)))
        }
        assertEquals(0L, lyricSeekPositionMs(200L, -500L, 90_000L))
        assertEquals(90_000L, lyricSeekPositionMs(89_900L, 500L, 90_000L))
    }

    @Test fun bakedDelayCuesMatchOffsetTimelineAtZeroOffset() {
        // Now Playing bakes the delay into the cues and reads positions at
        // offset 0; that must select exactly the lines the old parallel
        // offset timeline selected, and tap-to-seek must land back on them.
        val raw = LrcParser.parse("[00:01.00]first\n[00:04.00]second\n[00:08.00]third")
        for (delay in listOf(-500, 0, 500, 1_900)) {
            val delayed = LyricsTiming(delayMs = delay).applyTo(raw)
            for (position in listOf(0L, 999L, 1_000L, 3_999L, 4_000L, 7_499L, 8_000L, 30_000L)) {
                assertEquals(
                    "delay=$delay pos=$position",
                    LrcParser.activeIndex(raw, effectiveLyricsPositionMs(position, delay.toLong())),
                    LrcParser.activeIndex(delayed, position),
                )
            }
            val target = lyricSeekPositionMs(delayed[2].timeMs, 0L, 90_000L)
            assertEquals(2, LrcParser.activeIndex(delayed, target))
            assertEquals(1, LrcParser.activeIndex(delayed, target - 1))
        }
    }
}
