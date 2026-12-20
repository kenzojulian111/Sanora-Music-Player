package com.sonora

import com.sonora.ui.nowplaying.platterAngle
import org.junit.Assert.assertEquals
import org.junit.Test

class PlatterTest {
    @Test fun constantRotationAtBothRefreshRates() {
        for (hz in listOf(60, 120)) {
            var angle = 350f
            repeat(hz) { angle = platterAngle(angle, 1_000_000_000L / hz, 1f) }
            assertEquals(35f, angle, .001f)
            assertEquals(angle, platterAngle(angle, 100_000_000L, 0f), 0f)
            assertEquals(angle + 2.25f, platterAngle(angle, 2_000_000_000L, 1f), .001f)
        }
    }
}
