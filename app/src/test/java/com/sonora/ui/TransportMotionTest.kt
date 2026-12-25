package com.sonora.ui

import com.sonora.ui.theme.MotionTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransportMotionTest {
    @Test fun tapsKeepTheCurrentSkipAndAtMostOnePendingCycle() {
        assertEquals(600, MotionTokens.SKIP_MS)
        assertEquals(1f, skipTarget(0f, 0f), 0f)
        assertEquals(2f, skipTarget(.4f, 1f), 0f)
        assertEquals(2f, skipTarget(.4f, 2f), 0f)
        assertEquals(3f, skipTarget(1.9f, 2f), 0f)
        assertEquals(3f, skipTarget(2f, 2f), 0f)
    }

    @Test fun skipTravelIsBoundedAndMonotonic() {
        assertEquals(0f, playerSkipEase(-.1f), 0f)
        assertEquals(1f, playerSkipEase(1.1f), 0f)
        for (step in 1..120) {
            assertTrue(playerSkipEase(step / 120f) >= playerSkipEase((step - 1) / 120f))
        }
    }
}
