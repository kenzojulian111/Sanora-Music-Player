package com.sonora.ui.nowplaying

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerMotionTest {
    @Test fun releaseFromCollapsedUsesDistanceAndFling() {
        assertEquals(0f, playerReleaseDestination(.01f, -900f, false), .001f)
        assertEquals(0f, playerReleaseDestination(.15f, -100f, false), .001f)
        assertEquals(1f, playerReleaseDestination(.15f, -1300f, false), .001f)
        assertEquals(1f, playerReleaseDestination(.42f, 0f, false), .001f)
        assertEquals(0f, playerReleaseDestination(.42f, 1300f, false), .001f)
    }

    @Test fun releaseFromExpandedUsesDistanceAndFling() {
        assertEquals(1f, playerReleaseDestination(.8f, 0f, true), .001f)
        assertEquals(0f, playerReleaseDestination(.5f, 0f, true), .001f)
        assertEquals(0f, playerReleaseDestination(.9f, 1300f, true), .001f)
        assertEquals(1f, playerReleaseDestination(.1f, -1300f, true), .001f)
    }
}
