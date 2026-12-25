package com.sonora.ui.nowplaying

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI

class ReelTapeMathTest {
    private val rMin = 20f
    private val rMax = 100f

    @Test fun endpointsMatchMinAndMaxRadii() {
        assertEquals(rMax, supplyTapeRadius(0f, rMin, rMax), 1e-4f)
        assertEquals(rMin, takeupTapeRadius(0f, rMin, rMax), 1e-4f)
        assertEquals(rMin, supplyTapeRadius(1f, rMin, rMax), 1e-4f)
        assertEquals(rMax, takeupTapeRadius(1f, rMin, rMax), 1e-4f)
    }

    @Test fun combinedTapeAreaIsConstantAcrossProgress() {
        val initialArea = PI * (rMax * rMax - rMin * rMin)
        for (p in listOf(0f, 0.25f, 0.5f, 0.6f, 0.75f, 1f)) {
            val rs = supplyTapeRadius(p, rMin, rMax)
            val rt = takeupTapeRadius(p, rMin, rMax)
            val area = PI * (rs * rs - rMin * rMin) + PI * (rt * rt - rMin * rMin)
            assertEquals(initialArea, area, 0.5)
        }
        // At 60% progress, take-up pack must be visibly thicker than supply pack.
        val supply60 = supplyTapeRadius(0.6f, rMin, rMax)
        val takeup60 = takeupTapeRadius(0.6f, rMin, rMax)
        org.junit.Assert.assertTrue(takeup60 > supply60)
    }

    @Test fun progressClampsZeroDurationAndOutOfRangeValues() {
        assertEquals(0f, tapeProgress(5_000L, 0L), 1e-6f)
        assertEquals(0f, tapeProgress(-100L, 10_000L), 1e-6f)
        assertEquals(1f, tapeProgress(20_000L, 10_000L), 1e-6f)
        assertEquals(0.5f, tapeProgress(5_000L, 10_000L), 1e-6f)
    }

    @Test fun playerThemeHasFiveEntriesWithNoReel() {
        val names = com.sonora.player.PlayerTheme.entries.map { it.name }
        assertEquals(listOf("Default", "Vinyl", "Poster", "Video", "Cassette"), names)
    }
}
