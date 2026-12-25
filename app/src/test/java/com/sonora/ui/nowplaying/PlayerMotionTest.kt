package com.sonora.ui.nowplaying

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerMotionTest {
    @Test fun dragTracksPixelsBetweenDockAndTopEvenWhenDirectionChanges() = runTest {
        var visible = false
        val motion = PlayerSheetMotion(this, false) { visible = it }.apply {
            height = 2400f
            miniInset = 20f
            miniCover = Rect(60f, 2020f, 170f, 2130f)
        }
        assertEquals(2000f, motion.travel, 0f)
        motion.drag(50f)
        assertFalse(visible)
        motion.drag(-500f)
        assertTrue(visible)
        assertEquals(500f, motion.progress * motion.travel, .01f)
        motion.drag(123f)
        assertEquals(377f, motion.progress * motion.travel, .01f)
        assertEquals(-1623f, motion.dragPlayer(-2000f), .01f)
        motion.release(0f)
        assertEquals(1f, motion.progress, 0f)
        motion.dragPlayer(650f)
        motion.dragPlayer(-300f)
        assertEquals(350f, (1f - motion.progress) * motion.travel, .01f)
        assertEquals(1650f, motion.dragPlayer(2000f), .01f)
        motion.release(0f)
        assertFalse(visible)
        assertFalse(motion.dragging)
    }

    @Test fun regrabFreezesTheCurrentFrameAndReleaseCanReverseTheSpring() = runTest {
        val clock = BroadcastFrameClock()
        var visible = false
        val motion = PlayerSheetMotion(CoroutineScope(coroutineContext + clock), false) { visible = it }
        motion.height = 2000f
        var time = 0L
        fun frames(count: Int) {
            testScheduler.runCurrent()
            repeat(count) {
                time += 16_000_000L
                clock.sendFrame(time)
                testScheduler.runCurrent()
            }
        }

        motion.open()
        frames(7)
        val caught = motion.progress
        assertTrue(caught in 0.05f..0.95f)
        assertTrue(motion.catchAnimation())
        frames(40)
        assertEquals(caught, motion.progress, 0f)
        motion.dragPlayer(50f)
        motion.release(2400f)
        frames(90)
        assertFalse(visible)
        assertEquals(0f, motion.progress, 0f)
        assertFalse(motion.catchAnimation())

        motion.drag(-2000f)
        motion.release(0f)
        motion.close()
        frames(6)
        assertTrue(motion.catchAnimation())
        motion.drag(-50f)
        motion.release(-2400f)
        frames(90)
        assertTrue(visible)
        assertEquals(1f, motion.progress, 0f)
        assertFalse(motion.catchAnimation())
    }

    @Test fun releaseFromCollapsedUsesDistanceAndFling() {
        assertEquals(0f, playerReleaseDestination(.01f, -900f, 0f), .001f)
        assertEquals(0f, playerReleaseDestination(.15f, -100f, 0f), .001f)
        assertEquals(1f, playerReleaseDestination(.15f, -1300f, 0f), .001f)
        assertEquals(1f, playerReleaseDestination(.42f, 0f, 0f), .001f)
        assertEquals(0f, playerReleaseDestination(.42f, 1300f, 0f), .001f)
    }

    @Test fun releaseFromExpandedUsesDistanceAndFling() {
        assertEquals(1f, playerReleaseDestination(.8f, 0f, 1f), .001f)
        assertEquals(0f, playerReleaseDestination(.5f, 0f, 1f), .001f)
        assertEquals(0f, playerReleaseDestination(.9f, 1300f, 1f), .001f)
        assertEquals(1f, playerReleaseDestination(.1f, -1300f, 1f), .001f)
    }

    @Test fun regrabUsesNearestEndpointUnlessVelocityWins() {
        assertEquals(0f, playerReleaseDestination(.49f, 0f, .4f), .001f)
        assertEquals(1f, playerReleaseDestination(.51f, 0f, .6f), .001f)
        assertEquals(0f, playerReleaseDestination(.51f, 850f, .6f, 800f), .001f)
        assertEquals(1f, playerReleaseDestination(.49f, -850f, .4f, 800f), .001f)
    }
}
