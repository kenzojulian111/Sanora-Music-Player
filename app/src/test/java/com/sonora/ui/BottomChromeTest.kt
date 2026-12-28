package com.sonora.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.*
import org.junit.Test

class BottomChromeTest {
    private val scroll = DockScroll(density = 2f)

    private fun move(dp: Float, extra: Float = 0f, source: NestedScrollSource = NestedScrollSource.UserInput) {
        assertEquals(Offset.Zero, scroll.onPostScroll(Offset(0f, dp * 2), Offset(0f, extra * 2), source))
    }

    @Test fun realTravelHasSeparateThresholdsAndDoesNotFlicker() {
        repeat(50) { move(-1f); move(1f) }
        move(-27f)
        assertFalse(scroll.compact)
        move(-1f)
        assertTrue(scroll.compact)
        repeat(50) { move(1f); move(-1f) }
        move(19f)
        assertTrue(scroll.compact)
        move(1f)
        assertFalse(scroll.compact)
    }

    @Test fun topAndActiveTabResetPendingTravelAndIgnoreFailedOrHorizontalDrags() {
        move(0f, -50f)
        move(-60f, source = NestedScrollSource.SideEffect)
        scroll.onPostScroll(Offset(-80f, 0f), Offset.Zero, NestedScrollSource.UserInput)
        assertFalse(scroll.compact)
        move(-30f)
        move(3f, extra = 1f, source = NestedScrollSource.SideEffect)
        assertFalse(scroll.compact)
        move(-30f)
        move(4f)
        assertTrue(scroll.compact)
        scroll.expand()
        move(-24f)
        assertFalse(scroll.compact)
    }

    @Test fun compactNavigationKeepsTheActiveIconAndSearchAlwaysOpensExpanded() {
        assertEquals(Symbol.Home, compactTab(BottomTab.Home)?.icon)
        assertEquals(Symbol.Library, compactTab(BottomTab.Library)?.icon)
        assertEquals(Symbol.Album, compactTab(BottomTab.Albums)?.icon)
        assertNull(compactTab(BottomTab.Search))
    }

    @Test fun playerWidthsAndTransitionsRespectLimits() {
        assertFalse(compactNext(289.99f))
        assertTrue(compactNext(290f))
        assertTrue(compactNext(300f))
        assertEquals(0f, dockFraction(-1f), 0f)
        assertEquals(0f, dockFraction(Float.NaN), 0f)
        assertEquals(.5f, dockFraction(.4f, .2f, .6f), .001f)
        assertEquals(1f, dockFraction(2f), 0f)
    }

    @Test fun horizontalSkipScalesWithWidthAndRejectsCancelledOrDiagonalGestures() {
        for (width in listOf(220, 272, 332, 400)) {
            assertEquals(TrackSwipe.Previous, trackSwipe(width * .27f, 0f, width, true))
            assertEquals(TrackSwipe.Next, trackSwipe(width * -.27f, 1f, width, true))
            assertEquals(TrackSwipe.Cancel, trackSwipe(width * .26f, 0f, width, true))
            assertEquals(TrackSwipe.Cancel, trackSwipe(width * -.36f, width * .4f, width, true))
            assertEquals(TrackSwipe.Cancel, trackSwipe(width * .5f, 0f, width, false))
        }
        assertEquals(TrackSwipe.Cancel, trackSwipe(90f, 0f, 0, true))
    }
}
