package com.sonora.ui.theme

import com.sonora.ui.nowplaying.playerDragProgress
import com.sonora.ui.nowplaying.playerReleaseDestination
import org.junit.Assert.*
import org.junit.Test

class SonoraMotionTest {
    @Test fun directionFollowsTabOrder() {
        // The retired tab left a gap between Home and Library.
        val ids = listOf(0, 2, 3, 4)
        for (from in ids.indices) for (to in ids.indices) {
            assertEquals(to.compareTo(from), tabDirection(ids[from], ids[to]))
        }
    }

    @Test fun dragIsOneToOneAndClamped() {
        assertEquals(.75f, playerDragProgress(.5f, -100f, 400f), 0f)
        assertEquals(.25f, playerDragProgress(.5f, 100f, 400f), 0f)
        assertEquals(1f, playerDragProgress(.9f, -500f, 400f), 0f)
        assertEquals(0f, playerDragProgress(.1f, 500f, 400f), 0f)
        assertEquals(.5f, playerDragProgress(.5f, 0f, 0f), 0f)
    }

    @Test fun flingOverridesDistance() {
        assertEquals(1f, playerReleaseDestination(.05f, -1300f, 0f), 0f)
        assertEquals(0f, playerReleaseDestination(.95f, 1300f, 1f), 0f)
        assertEquals(0f, playerReleaseDestination(.25f, 0f, 0f), 0f)
        assertEquals(1f, playerReleaseDestination(.26f, 0f, 0f), 0f)
        assertEquals(1f, playerReleaseDestination(.72f, 0f, 1f), 0f)
        assertEquals(0f, playerReleaseDestination(.71f, 0f, 1f), 0f)
    }

    @Test fun onlyZeroSkipsStaggerAndSettlesOpaque() {
        for (scale in listOf(0f, .5f, 1f)) {
            val reduced = reduceMotion(scale)
            assertEquals(scale == 0f, reduced)
            assertEquals(if (reduced) 0 else 220, motionDuration(220, reduced))
            assertEquals(if (reduced) 1f else 0f, entranceFraction(0f, 140, 200, reduced), 0f)
            assertEquals(1f, entranceFraction(350f, 140, 200, reduced), 0f)
        }
    }

    @Test fun equalizerRequiresAllThreeConditions() {
        for (mask in 0..7) assertEquals(mask == 3,
            loopEnabled(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0))
        assertFalse(loopEnabled(playing = true, resumed = true, reduced = false, active = false))
    }

    @Test fun staggerSettlesEvenWhenMotionIsDisabledDuringTheLastRow() {
        val delay = 5 * SonoraMotion.Stagger
        assertEquals(0f, entranceFraction(110f, delay, 200, false), 0f)
        assertEquals(.5f, entranceFraction(240f, delay, 200, false), 0f)
        assertEquals(1f, entranceFraction(240f, delay, 200, true), 0f)
        assertEquals(1f, entranceFraction(0f, 0, motionDuration(200, true), false), 0f)
        assertEquals(1f, entranceFraction(SonoraMotion.Glow.toFloat(), delay, 200, false), 0f)
    }

    @Test fun sharedSpringsKeepTheSameDampingAcrossVectorAndScalarProperties() {
        assertEquals(.74f, SonoraMotion.TactilePress.dampingRatio, 0f)
        assertEquals(.84f, SonoraMotion.GlassGlide.dampingRatio, 0f)
        assertEquals(.88f, SonoraMotion.SheetSettle.dampingRatio, 0f)
        assertEquals(SonoraMotion.GlassGlide.dampingRatio, SonoraMotion.springSpatial<androidx.compose.ui.unit.Dp>().dampingRatio, 0f)
        assertTrue(SonoraMotion.SheetSettle.stiffness > SonoraMotion.GlassGlide.stiffness)
    }
}
