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
    @Test fun reducedSheetClampsStaleBoundsAndSettlesAtTheConfiguredFlingSpeed() = runTest {
        var visible = false
        val motion = PlayerSheetMotion(this, false) { visible = it }.apply {
            reduced = true
            flingThreshold = 400f
            height = 0f
            miniCover = Rect(20f, 2000f, 68f, 2048f)
        }
        assertEquals(1f, motion.travel, 0f)
        motion.height = 800f
        assertEquals(800f, motion.travel, 0f)
        motion.drag(-40f)
        motion.release(-400f)
        assertEquals(0f, motion.progress, 0f)
        assertFalse(visible)
        motion.drag(-40f)
        motion.release(-401f)
        assertEquals(1f, motion.progress, 0f)
        assertTrue(visible)
        motion.drag(40f)
        motion.release(400f)
        assertEquals(1f, motion.progress, 0f)
        motion.drag(40f)
        motion.release(401f)
        assertEquals(0f, motion.progress, 0f)
        assertFalse(visible)
        assertFalse(motion.catchAnimation())
        motion.open()
        assertEquals(1f, motion.progress, 0f)
        motion.close()
        assertEquals(0f, motion.progress, 0f)
    }

    @Test fun directSkipWinsOverQueueOrderOnlyForTheNextChange() {
        val feedback = SkipFeedback()
        feedback.request(1, 500L)
        assertEquals(1, feedback.direction(skipDirection(1, 0, 2), 600L))
        feedback.clear()
        assertEquals(-1, feedback.direction(-1, 620L))
        feedback.request(-1, 800L)
        assertEquals(-1, feedback.direction(1, 900L))
        assertEquals(1, feedback.direction(1, 3000L))
    }

    @Test fun skipDirectionFollowsAdjacentTracksAndQueueWraps() {
        assertEquals(1, skipDirection(1, 2, 5))
        assertEquals(-1, skipDirection(2, 1, 5))
        assertEquals(1, skipDirection(4, 0, 5))
        assertEquals(-1, skipDirection(0, 4, 5))
        assertEquals(1, skipDirection(0, 1, 2))
        assertEquals(-1, skipDirection(1, 0, 2))
    }

    @Test fun sheetContentWaitsForTheShellAndClampsBeyondItsFadeWindow() {
        assertEquals(0f, playerFade(.20f, .28f, .94f), 0f)
        assertEquals(.5f, playerFade(.61f, .28f, .94f), .001f)
        assertEquals(1f, playerFade(1f, .28f, .94f), 0f)
    }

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
