package com.sonora

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.playback.PlaybackState
import com.sonora.ui.MiniPlayerBar
import com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.sonora.ui.nowplaying.NowPlayingScreen
import com.sonora.ui.nowplaying.PlayerSheetMotion
import com.sonora.ui.nowplaying.rememberPlayerMotion
import com.sonora.ui.theme.SonoraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test

class PlayerMotionGestureTest {
    @get:Rule val ui = createComposeRule()
    private lateinit var motion: PlayerSheetMotion

    private fun player() {
        val playback = PlaybackState(currentId = "motion", title = "Motion test", durationMs = 60000)
        ui.setContent {
            SonoraTheme {
                var visible by remember { mutableStateOf(false) }
                motion = rememberPlayerMotion(false) { visible = it }
                Box(Modifier.fillMaxSize().onSizeChanged { motion.height = it.height.toFloat() }) {
                    MiniPlayerBar(playback, null, motion::open, { fail("Unexpected toggle") },
                        { fail("Unexpected skip") }, rememberLayerBackdrop(), motion, { fail("Unexpected previous") },
                        modifier = Modifier.align(Alignment.BottomCenter),
                        coverModifier = Modifier.onGloballyPositioned { motion.miniCover = it.boundsInRoot() },
                        expandProgress = { motion.progress })
                    if (visible) NowPlayingScreen(playback, null, AudioSignalPathDiagnostics(),
                        false, {}, {}, motion, {}, { fail("Unexpected seek") }, {}, {}, {}, {}, {}, {}, emptyList())
                }
            }
        }
        ui.waitForIdle()
    }

    @Test fun dragFollowsEveryPixelAndReversesInBothDirections() {
        player()
        val span = motion.travel
        val coverStart = if (motion.reduced) span else motion.miniCover.top
        val upward = Offset(0f, -span * .4f)
        val root = ui.onRoot()
        val artwork = ui.onNodeWithContentDescription("Now Playing artwork")
        root.performTouchInput {
            down(center.copy(y = motion.miniCover.center.y))
            moveBy(upward, 120)
        }
        ui.runOnIdle { assertEquals(.4f * span, motion.progress * span, 1f) }
        assertEquals(.6f * coverStart, artwork.fetchSemanticsNode().boundsInRoot.top, 1f)
        root.performTouchInput { moveBy(upward * -.5f, 100) }
        ui.runOnIdle { assertEquals(.2f * span, motion.progress * span, 1f) }
        assertEquals(.8f * coverStart, artwork.fetchSemanticsNode().boundsInRoot.top, 1f)
        root.performTouchInput { moveBy(upward, 120); advanceEventTime(200); up() }
        ui.runOnIdle { assertEquals(1f, motion.progress, 0f) }
        root.performTouchInput {
            down(center.copy(y = height * .15f))
            moveBy(-upward, 120)
        }
        ui.runOnIdle { assertEquals(.6f * span, motion.progress * span, 1f) }
        root.performTouchInput { moveBy(upward * .5f, 100) }
        ui.runOnIdle { assertEquals(.8f * span, motion.progress * span, 1f) }
        root.performTouchInput { cancel() }
        ui.runOnIdle {
            assertFalse(motion.dragging)
            assertEquals(1f, motion.progress, 0f)
        }
    }

    @Test fun touchStopsTheSpringAndCanReverseItBeforeLanding() {
        player()
        ui.mainClock.autoAdvance = false
        try {
            for (opening in listOf(true, false)) {
                ui.runOnUiThread {
                    if (opening) motion.open() else motion.close()
                }
                ui.mainClock.advanceTimeBy(64)
                val caught = motion.progress
                assertTrue(caught > .05f && caught < .95f)
                val root = ui.onRoot()
                root.performTouchInput { down(center.copy(y = height * .75f)) }
                ui.mainClock.advanceTimeBy(240)
                assertEquals(caught, motion.progress, .001f)
                val delta = motion.travel * if (opening) .04f else -.04f
                root.performTouchInput { moveBy(Offset(0f, delta), 50) }
                ui.mainClock.advanceTimeByFrame()
                assertEquals(caught * motion.travel - delta, motion.progress * motion.travel, 1f)
                root.performTouchInput { cancel() }
                ui.mainClock.advanceTimeBy(1000)
                assertEquals(if (opening) 1f else 0f, motion.progress, 0f)
            }
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }
}
