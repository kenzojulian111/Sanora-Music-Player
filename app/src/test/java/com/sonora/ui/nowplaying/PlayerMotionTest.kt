package com.sonora.ui.nowplaying

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerMotionTest {
    @Test fun releaseDirectionOverridesDistanceButIgnoresJitter() {
        assertFalse(shouldOpenPlayer(.01f, -900f, 420f))
        assertFalse(shouldOpenPlayer(.15f, -100f, 420f))
        assertTrue(shouldOpenPlayer(.15f, -900f, 420f))
        assertTrue(shouldOpenPlayer(.42f, 0f, 420f))
        assertFalse(shouldOpenPlayer(.42f, 900f, 420f))
    }

    @Test fun shortDragsSettleAndDownwardFlingsDismiss() {
        assertFalse(shouldDismissPlayer(.08f, .1f))
        assertTrue(shouldDismissPlayer(.24f, 0f))
        assertTrue(shouldDismissPlayer(.05f, 1.3f))
        assertFalse(shouldDismissPlayer(.3f, -1.2f))
        assertFalse(shouldDismissPlayer(.005f, 2f))
    }
}
