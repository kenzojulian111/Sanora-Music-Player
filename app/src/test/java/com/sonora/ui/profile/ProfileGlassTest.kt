package com.sonora.ui.profile

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.sonora.ui.components.GlassTier
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileGlassTest {
    private val panel = Rect(20f, 40f, 320f, 540f)

    @Test fun avatarCenterRelativeToPanel() {
        assertEquals(TransformOrigin(.8f, .1f), profileOrigin(Rect(240f, 70f, 280f, 110f), panel))
        assertEquals(TransformOrigin(1f, 0f), profileOrigin(Rect(340f, 0f, 380f, 40f), panel))
        assertEquals(TransformOrigin(0f, 1f), profileOrigin(Rect(-50f, 550f, -10f, 590f), panel))
    }

    @Test fun missingGeometryUsesFallback() {
        val fallback = TransformOrigin(.9f, .08f)
        assertEquals(fallback, profileOrigin(null, panel))
        assertEquals(fallback, profileOrigin(panel, Rect.Zero))
        assertEquals(fallback, profileOrigin(panel, null))
        assertEquals(fallback, profileOrigin(Rect.Zero, panel))
        assertEquals(fallback, profileOrigin(Rect(Float.NaN, 10f, 90f, 40f), panel))
        assertEquals(fallback, profileOrigin(panel, Rect(0f, 0f, Float.POSITIVE_INFINITY, 1f)))
    }

    @Test fun reopenCancelsPendingNavigation() {
        val menu = ProfileMenuState { false }
        menu.show(panel)
        menu.close { fail() }
        assertTrue(menu.mounted && menu.closing)
        menu.show(panel)
        menu.finishClose()
        assertTrue(menu.mounted && !menu.closing)
        var calls = 0
        menu.close { assertFalse(menu.mounted); calls++ }
        menu.close { fail() }
        menu.finishClose()
        menu.finishClose()
        assertFalse(menu.mounted)
        assertEquals(1, calls)
    }

    @Test fun reducedMotionReleasesTouchesImmediately() {
        val menu = ProfileMenuState { true }
        menu.show(null)
        assertTrue(menu.mounted)
        menu.close()
        assertFalse(menu.mounted || menu.closing)
    }

    @Test fun oldExitCannotFinishANewerClose() {
        val menu = ProfileMenuState { false }
        menu.show(panel)
        menu.close { fail("Cancelled navigation") }
        val first = menu.phase
        menu.show(null)
        var navigated = false
        menu.close { navigated = true }
        menu.finishClose(first)
        assertTrue(menu.mounted && menu.closing)
        assertFalse(navigated)
        menu.finishClose(menu.phase)
        assertTrue(navigated)
        assertFalse(menu.mounted)
    }

    @Test fun fadeZoomAndBlurReverseFromTheCurrentFrameAndDeferNavigation() = runTest {
        val menu = ProfileMenuState { false }
        val motion = ProfileGlassMotion(menu)
        val clock = BroadcastFrameClock()
        fun frame(ms: Long) {
            runCurrent()
            clock.sendFrame(ms * 1_000_000)
            runCurrent()
        }
        fun animate() = launch(clock) { motion.animate(menu.phase, reduced = false) }
        menu.show(panel)
        assertEquals(.76f, motion.scale.value, 0f)
        assertEquals(-12f, motion.liftDp.value, 0f)
        val enter = animate()
        frame(0)
        frame(90)
        assertTrue(motion.opacity.value in .01f..0.99f)
        assertTrue(motion.scale.value in .77f..0.99f)
        assertTrue(motion.liftDp.value in -11.9f..-0.1f)
        assertTrue(motion.scrim.value in .01f..0.99f)
        assertTrue(menu.blur.value in .01f..0.99f)
        frame(190)
        assertEquals(1f, motion.opacity.value, 0f)
        assertTrue(menu.blur.value < 1f)
        frame(260)
        assertEquals(1f, menu.blur.value, 0f)
        frame(1200)
        assertTrue(enter.isCompleted)

        menu.close { fail("A reversed exit must not navigate") }
        val exit = animate()
        frame(1220)
        frame(1310)
        val fading = motion.opacity.value
        val shrinking = motion.scale.value
        assertTrue(fading in .01f..0.99f && shrinking in .79f..0.99f)
        menu.show(panel)
        exit.cancel()
        val reverse = animate()
        frame(1310)
        assertEquals(fading, motion.opacity.value, .001f)
        assertEquals(shrinking, motion.scale.value, .001f)
        frame(1420)
        assertTrue(motion.opacity.value > fading && motion.scale.value > shrinking)
        frame(2510)
        assertTrue(reverse.isCompleted && menu.mounted && !menu.closing)

        var navigated = false
        menu.close { navigated = true }
        val close = animate()
        frame(2600)
        frame(2770)
        assertTrue(menu.mounted && !navigated)
        frame(2780)
        assertTrue(close.isCompleted && navigated)
        assertFalse(menu.mounted || menu.closing)
        assertEquals(0f, motion.opacity.value, 0f)
        assertEquals(0f, motion.scrim.value, 0f)
        assertEquals(0f, menu.blur.value, 0f)
        assertEquals(.78f, motion.scale.value, 0f)
        assertEquals(-10f, motion.liftDp.value, 0f)
    }

    @Test fun disablingMotionDuringExitDoesNotNeedAnotherFrame() = runTest {
        var reduced = false
        val menu = ProfileMenuState { reduced }
        val motion = ProfileGlassMotion(menu)
        menu.show(panel)
        var navigated = false
        menu.close { navigated = true }
        reduced = true
        motion.animate(menu.phase, menu.reduced())
        assertTrue(navigated && !menu.mounted)
        menu.show(panel)
        motion.animate(menu.phase, menu.reduced())
        assertEquals(1f, motion.opacity.value, 0f)
        assertEquals(1f, motion.scale.value, 0f)
        assertEquals(0f, motion.liftDp.value, 0f)
        menu.close()
        assertFalse(menu.mounted)
    }

    @Test fun glassUsesTintThenBlurThenLensAndHonorsReducedEffects() {
        for (api in 26..36) {
            val style = profileGlassStyle(api)
            val expected = when {
                api < 31 -> GlassTier.Frost
                api < 33 -> GlassTier.Blur
                else -> GlassTier.Lens
            }
            assertEquals(expected, style.tier)
            assertEquals(if (api < 31) 0 else 28, style.blurDp)
            assertTrue(style.topAlpha in .48f..0.62f && style.bottomAlpha in style.topAlpha..0.62f)
            assertTrue(style.scrimAlpha in .28f..0.38f)
            assertEquals(GlassTier.Frost, profileGlassStyle(api, reducedEffects = true).tier)
            assertEquals(0, profileGlassStyle(api, reducedEffects = true).blurDp)
        }
    }

    @Test fun whiteArtworkUnderTheBrightestTintStillLeavesReadableSecondaryText() {
        for (api in listOf(26, 31, 33)) {
            val style = profileGlassStyle(api)
            // White after the panel's color filter is 64% gray. Allow extra light for the bevel.
            val source = if (style.tier == GlassTier.Frost) Color.Black.copy(style.scrimAlpha).compositeOver(Color.White)
                else Color(.68f, .68f, .68f)
            val tinted = style.tint.copy(style.topAlpha).compositeOver(source)
            val shade = style.labelShade + style.sheenAlpha + .01f
            val panel = Color.Black.copy(shade).compositeOver(Color.White.copy(style.sheenAlpha).compositeOver(tinted))
            val text = ProfileSecondaryText.compositeOver(panel)
            val contrast = (text.luminance() + .05f) / (panel.luminance() + .05f)
            assertTrue("API $api contrast $contrast", contrast >= 4.5f)
        }
    }
}
