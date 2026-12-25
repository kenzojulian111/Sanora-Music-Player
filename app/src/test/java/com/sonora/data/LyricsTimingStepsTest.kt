package com.sonora.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsTimingStepsTest {
    @Test fun delayMovesEveryTimestampByOneTenthAndCanBeUndone() {
        val raw = LrcParser.parse("[00:01.125]<00:01.125>one <00:02.050>two<00:03.020>")
        val later = LyricsTiming().stepDelay(1)
        val line = later.applyTo(raw).single()
        assertEquals(1_225L, line.timeMs)
        assertEquals(listOf(1_225L, 2_150L, 3_120L), line.marks.map { it.timeMs })
        assertEquals(2_150L, line.wordTimings.last().startMs)
        assertEquals(1_025L, LyricsTiming().stepDelay(-1).applyTo(raw).single().timeMs)
        assertEquals(raw, later.stepDelay(-1).applyTo(raw))
    }

    @Test fun durationStepsAccumulateExactlyAndScaleIntermediateLines() {
        val raw = LrcParser.parse("[00:00]start\n[02:02.160]middle\n[04:04.321]end")
        val span = raw.last().timeMs
        val longer = LyricsTiming().stepDuration(1, span).stepDuration(1, span)
        assertEquals(listOf(0L, 122_260L, 244_521L), longer.applyTo(raw).map { it.timeMs })
        assertEquals(244_221L, LyricsTiming().stepDuration(-1, span).applyTo(raw).last().timeMs)
        assertEquals(raw, longer.stepDuration(-1, span).stepDuration(-1, span).applyTo(raw))
    }

    @Test fun durationUsesLastWordEndRelativeToCueBeforeApplyingDelay() {
        val raw = LrcParser.parse("[01:02]<01:02>one <01:03>two<01:04>")
        val timing = LyricsTiming().stepDelay(1).stepDuration(1, 4_000L)
        val line = timing.applyTo(raw, 60_000L).single()
        assertEquals(2_150L, line.timeMs)
        assertEquals(3_175L, line.wordTimings.first().endMs)
        assertEquals(4_200L, line.wordTimings.last().endMs)
        assertEquals(4_200L, line.marks.last().timeMs)
    }
}
