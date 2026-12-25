package com.sonora.ui.nowplaying

import com.sonora.data.LrcParser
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
}
