package com.sonora.ui.nowplaying

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import com.sonora.data.LyricLine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricMotionTest {
    @Test fun multiplePositionTicksInOneLineEmitOnlyOneIndex() = runBlocking {
        val lines = listOf(LyricLine(100, "One"), LyricLine(800, "Two"))
        val position = mutableLongStateOf(0)
        val active = activeLyricIndex(lines, true, { position.longValue }, 0L)
        val events = mutableListOf<Int>()
        val observer = launch(start = CoroutineStart.UNDISPATCHED) {
            snapshotFlow { active.value }.collect { events.add(it) }
        }
        for (ms in listOf(10L, 100L, 120L, 740L, 799L, 800L, 900L, 200L)) {
            position.longValue = ms
            Snapshot.sendApplyNotifications()
            yield()
        }
        observer.cancelAndJoin()
        assertEquals(listOf(-1, 0, 1, 0), events)
        assertEquals(-1, activeLyricIndex(lines, false, { error("Plain lyrics have no clock") }, 0L).value)
    }

    @Test fun focusDepthIsSymmetricAndSaturatesAtThreeRows() {
        val expected = listOf(
            LyricDepth(1f, 1f, 0f), LyricDepth(.53f, .965f, 1.2f),
            LyricDepth(.31f, .94f, 2.6f), LyricDepth(.17f, .92f, 4.2f),
        )
        for (distance in -8..8) {
            val depth = expected[kotlin.math.abs(distance).coerceAtMost(3)]
            assertEquals(depth, lyricDepth(10 + distance, 10, false, false, false, true))
            assertEquals(depth.copy(blurDp = 0f), lyricDepth(10 + distance, 10, false, false, false, false))
        }
        assertEquals(380, LYRIC_DEPTH_MS)
    }

    @Test fun browsingAndSelectionStaySharpEvenWhenTheActiveLineChanges() {
        assertEquals(LyricDepth(1f, 1f, 0f), lyricDepth(3, -1, false, false, false, true))
        for (active in 0..6) {
            val browsing = lyricDepth(3, active, true, false, false, true)
            assertTrue(browsing.alpha >= .85f)
            assertEquals(0f, browsing.blurDp, 0f)
            assertEquals(LyricDepth(1f, 1f, 0f), lyricDepth(3, active, false, true, true, true))
            assertEquals(LyricDepth(.46f, 1f, 0f), lyricDepth(3, active, true, true, false, true))
        }
    }

    @Test fun measuredRowCentersIncludeReadingsAndNegativeListPadding() {
        for (rowHeight in listOf(52, 87, 141)) {
            // A 1000 px viewport with 310 px of top padding. Row offsets exclude padding.
            val offset = lyricTargetOffset(-310, 690, rowHeight)
            assertEquals(310f, offset + 310f + rowHeight / 2f, .001f)
            // The same list is clipped by a 400 px dock. Its origin shifts by 31% of 400.
            assertEquals(186f, offset + 310f + rowHeight / 2f - 400f * LYRIC_ANCHOR, .001f)
        }
        assertEquals(133f, lyricTargetOffset(0, 500, 44), .001f)
    }

    @Test fun initialAndFarJumpsSnapAndDuplicateReportsDoNotRestartScrolling() {
        assertEquals(LyricTravel.Snap, lyricTravel(-1, 0, 12f, false))
        for (sign in listOf(-1, 1)) {
            assertEquals(LyricTravel.Glide, lyricTravel(10, 10 + 6 * sign, 100f * sign, false))
            assertEquals(LyricTravel.Snap, lyricTravel(10, 10 + 7 * sign, 130f * sign, false))
            assertEquals(LyricTravel.Snap, lyricTravel(10, 10 + sign, 25f * sign, true))
            assertEquals(LyricTravel.None, lyricTravel(10, 10, .5f * sign, false))
        }
        assertEquals(LyricTravel.None, lyricTravel(10, 10, 0f, false))
        // A changed reading height is meaningful even if the timestamp did not advance.
        assertEquals(LyricTravel.Glide, lyricTravel(10, 10, 20f, false))
    }

    @Test fun onlyIdleVisibleSyncedBrowsingCanStartTheResumeTimer() {
        assertEquals(3500L, LYRIC_IDLE_MS)
        for (mask in 0..63) {
            assertEquals(mask == 3, resumeLyricsAfterIdle(
                synced = mask and 1 != 0, visible = mask and 2 != 0,
                following = mask and 4 != 0, interacting = mask and 8 != 0,
                selecting = mask and 16 != 0, suspended = mask and 32 != 0,
            ))
        }
    }
}
