package com.sonora.ui

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.sonora.ui.components.GlassStyle
import com.sonora.ui.components.GlassTier
import com.sonora.ui.components.glassCropSize
import com.sonora.ui.components.glassSampleRect
import com.sonora.ui.components.glassTier
import com.sonora.ui.components.lensOffset
import com.sonora.ui.components.miniPlayerProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FloatingGlassTest {
    @Test fun chromeUsesTheSameTierOnAllSupportedReleases() {
        for (api in 26..36) {
            val style = GlassStyle(glassTier(api))
            val expected = when (api) {
                in 26..30 -> GlassTier.Frost
                in 31..32 -> GlassTier.Blur
                else -> GlassTier.Lens
            }
            assertEquals(expected, style.tier)
            assertEquals(if (api < 31) 0 else 22, style.blurDp)
            assertTrue(style.topAlpha in .38f..0.52f && style.bottomAlpha in style.topAlpha..0.52f)
            assertEquals(GlassTier.Frost, glassTier(api, reduced = true))
        }
    }

    @Test fun sampleAccountsForBothRootPositionsAndResize() {
        val origin = IntOffset(11, 101)
        val page = IntSize(400, 800)
        val pill = IntOffset(25, 800)
        val size = IntSize(372, 64)
        assertEquals(IntRect(14, 699, 386, 763), glassSampleRect(origin, page, pill, size))
        assertEquals(IntRect(14, 699, 301, 722), glassSampleRect(origin, IntSize(301, 722), pill, size))
        assertEquals(IntRect(0, 0, 362, 44), glassSampleRect(origin, page, IntOffset(1, 81), size))
        assertEquals(IntRect(326, 728, 386, 788), glassSampleRect(origin, page, IntOffset(337, 829), IntSize(60, 60)))
    }

    @Test fun noSampleUntilThePageAndControlActuallyIntersect() {
        val page = IntSize(300, 700)
        val size = IntSize(260, 64)
        val zero = IntOffset.Zero
        assertNull(glassSampleRect(zero, IntSize.Zero, zero, size))
        assertNull(glassSampleRect(zero, page, zero, IntSize.Zero))
        for (pos in listOf(IntOffset(300, 1), IntOffset(-260, 2), IntOffset(3, 700), IntOffset(4, -64))) {
            assertNull(glassSampleRect(zero, page, pos, size))
        }
        assertNull(glassSampleRect(IntOffset(Int.MIN_VALUE, 0), page, IntOffset(Int.MAX_VALUE, 0), size))
    }

    @Test fun halfScaleNeverTruncatesRightOrBottomEdge() {
        assertEquals(IntSize(150, 32), glassCropSize(IntSize(300, 64)))
        assertEquals(IntSize(151, 33), glassCropSize(IntSize(301, 65)))
        assertEquals(IntSize(1, 1), glassCropSize(IntSize(1, 1)))
    }

    @Test fun lensUsesTabOrderAndClampsOvershootAndInvalidOffsets() {
        val tabs = BottomTab.pillTabs
        for ((index, tab) in listOf(BottomTab.Home, BottomTab.Radio, BottomTab.Library, BottomTab.Albums).withIndex()) {
            val x = tabs.indexOf(tab).toFloat()
            assertEquals(index.toFloat(), lensOffset(x, tabs.size, false), 0f)
            assertEquals(3f - index, lensOffset(x, tabs.size, true), 0f)
        }
        assertFalse(BottomTab.Search in tabs)
        assertEquals(.75f, lensOffset(1.25f, 3, true), 0f)
        assertEquals(0f, lensOffset(-.1f, 3, false), 0f)
        assertEquals(2f, lensOffset(2.1f, 3, false), 0f)
        assertEquals(0f, lensOffset(Float.NaN, 3, false), 0f)
        assertEquals(0f, lensOffset(1f, 0, true), 0f)
    }

    @Test fun springCanBeCaughtAndDraggedWithoutJumpingOrLosingTheNewSelection() = runTest {
        val clock = BroadcastFrameClock()
        val lens = GlassPillMotion(CoroutineScope(coroutineContext + clock), 0)
        fun frame(ms: Long) {
            runCurrent()
            clock.sendFrame(ms * 1_000_000)
            runCurrent()
        }
        lens.animateTo(2)
        frame(0)
        frame(80)
        val x = lens.position
        assertTrue(x > 0f && x < 2f)
        assertTrue(lens.stretch > 0f && lens.stretch <= .055f)
        lens.startDrag()
        assertEquals(x, lens.position, 0f)
        lens.dragTo(1.4f)
        lens.release(1)
        frame(96)
        frame(1200)
        assertTrue(lens.isFlat)
        assertEquals(1f, lens.position, 0f)
        assertEquals(0f, lens.stretch, 0f)
        lens.reduceMotion = true
        lens.animateTo(2)
        assertEquals(2f, lens.position, 0f)
        assertTrue(lens.isFlat)
    }

    @Test fun progressIsBoundedEvenForStreamsAndUnknownDurations() {
        assertEquals(0f, miniPlayerProgress(100, 0), 0f)
        assertEquals(0f, miniPlayerProgress(100, -1), 0f)
        assertEquals(0f, miniPlayerProgress(Long.MIN_VALUE, 500), 0f)
        assertEquals(.4f, miniPlayerProgress(72_000, 180_000), .00001f)
        assertEquals(1f, miniPlayerProgress(Long.MAX_VALUE, 100), 0f)
        assertEquals(1f, miniPlayerProgress(Long.MAX_VALUE, Long.MAX_VALUE), 0f)
    }

    @Test fun labelsRemainLegibleOnFilteredWhiteArtwork() {
        val style = GlassStyle(GlassTier.Blur)
        val sample = Color(.64f, .64f, .64f)
        fun checkText(text: Color, background: Color) {
            val ratio = (text.compositeOver(background).luminance() + .05f) / (background.luminance() + .05f)
            assertTrue("contrast = $ratio", ratio >= 4.5f)
        }
        val middle = style.tint.copy((style.topAlpha + style.bottomAlpha) / 2).compositeOver(sample)
        val title = Color.White.copy(style.sheenAlpha * .4f).compositeOver(style.tint.copy(style.topAlpha).compositeOver(sample))
        checkText(Color.White, title)
        checkText(Color.White.copy(.9f), middle)
        checkText(InactiveTab, middle)
        checkText(ActiveChampagne, SelectionFill.compositeOver(SelectionShade.compositeOver(middle)))
    }
}
