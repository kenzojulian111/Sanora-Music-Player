package com.sonora.ui.replay

import androidx.compose.ui.graphics.Color
import com.sonora.ui.theme.ArtworkPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayPagerTransitionsTest {
    @Test fun pageOffsetMath() {
        assertEquals(0f, calculatePageOffset(1, 1, 0f), 0.001f)
        assertEquals(2.25f, calculatePageOffset(2, 0, .25f), 0.001f)
        assertEquals(-0.75f, calculatePageOffset(0, 1, .25f), 0.001f)
    }

    @Test fun wrappedZoomEndpointsAndClamp() {
        var s = 0f; var a = 0f; var r = 0f
        wrappedZoom(0f) { scale, opacity, angle -> s = scale; a = opacity; r = angle }
        assertEquals(1f, s, .001f); assertEquals(1f, a, .001f); assertEquals(0f, r, .001f)
        wrappedZoom(.5f) { scale, opacity, angle -> s = scale; a = opacity; r = angle }
        assertEquals(.89f, s, .001f); assertEquals(.6f, a, .001f); assertEquals(-2f, r, .001f)
        wrappedZoom(2f) { scale, opacity, angle -> s = scale; a = opacity; r = angle }
        assertEquals(.78f, s, .001f); assertEquals(.2f, a, .001f); assertEquals(-8f, r, .001f)
    }

    @Test fun storyCubePivotFollowsSeamDirection() {
        var pivot = -1f; var opacity = -1f; var angle = 0f
        storyCube(.4f) { p, o, a -> pivot = p; opacity = o; angle = a }
        assertEquals(1f, pivot, .001f); assertEquals(.82f, opacity, .001f); assertEquals(-16.8f, angle, .01f)
        storyCube(-.4f) { p, o, a -> pivot = p; opacity = o; angle = a }
        assertEquals(0f, pivot, .001f); assertEquals(16.8f, angle, .01f)
        storyCube(3f) { _, o, a -> opacity = o; angle = a }
        assertEquals(-45f, angle, .001f); assertEquals(0f, opacity, .001f)
    }

    @Test fun cardStackTwoDirectionParams() {
        var s = 0f; var a = 0f; var shift = -1f
        cardStack(-1f, 1000f) { scale, opacity, sh -> s = scale; a = opacity; shift = sh }
        assertEquals(1f, s, .001f); assertEquals(1f, a, .001f); assertEquals(0f, shift, .001f)
        cardStack(.5f, 1000f) { scale, opacity, sh -> s = scale; a = opacity; shift = sh }
        assertEquals(.95f, s, .001f); assertEquals(.675f, a, .001f); assertEquals(350f, shift, .001f)
        cardStack(2f, 1000f) { scale, opacity, sh -> s = scale; a = opacity; shift = sh }
        assertEquals(.90f, s, .001f); assertEquals(.35f, a, .001f); assertEquals(1400f, shift, .001f)
    }

    @Test fun counterClampsAndRounds() {
        assertEquals(0L, counterValue(1000L, 0f))
        assertEquals(500L, counterValue(1000L, .5f))
        assertEquals(1000L, counterValue(1000L, 1.5f))
        assertEquals(0L, counterValue(-5L, 1f))
        assertEquals(0L, counterValue(1000L, Float.NaN))
        assertEquals(4L, counterValue(7L, .5f))
    }

    @Test fun revealGateNeverSticksHidden() {
        assertTrue(shouldReveal(isActive = true, reduceMotion = false))
        assertFalse(shouldReveal(isActive = false, reduceMotion = false))
        assertFalse(shouldReveal(isActive = true, reduceMotion = true))
    }

    @Test fun meshAccentFallsBackToThemeSeedWithoutArtwork() {
        val theme = ReplayThemeSpec(2026)
        assertEquals(Color(theme.palette[0]), meshAccent(theme, null))
        assertEquals(Color(theme.palette[0]), meshAccent(theme, ArtworkPalette.Neutral))
    }

    @Test fun allTransitionStylesExistForDebugPreview() {
        assertEquals(
            setOf(ReplayTransitionStyle.WrappedZoom, ReplayTransitionStyle.StoryCube, ReplayTransitionStyle.CardStack),
            ReplayTransitionStyle.entries.toSet(),
        )
    }
}
