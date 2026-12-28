package com.sonora.ui.library

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailHeaderTest {
    @Test fun brightArtworkIsFullyMaskedBeforeTheContainerEnds() {
        val stops = detailScrimStops.toList()
        assertTrue(stops.zipWithNext().all { (a, b) -> a.first < b.first })
        assertEquals(1f, stops.last().first, 0f)
        val opaque = stops.indexOfFirst { it.second.alpha == 1f }
        assertTrue(opaque > 0 && stops[opaque].first in 0.82f..0.88f)
        assertTrue(stops[opaque - 1].second.compositeOver(Color.White) != Color.Black)
        for ((_, scrim) in stops.drop(opaque)) {
            assertEquals(Color.Black, scrim.compositeOver(Color.White))
            assertEquals(Color.Black, scrim.compositeOver(Color.Magenta))
        }
    }

    @Test fun collapseFollowsMeasuredHeightWithOrWithoutExtraMetadata() {
        assertEquals(0f, detailScrollProgress(0, 0, 0), 0f)
        for (height in listOf(320, 400, 1024)) {
            assertEquals(0f, detailScrollProgress(0, -1, height), 0f)
            assertEquals(.5f, detailScrollProgress(0, height / 2, height), 0f)
            assertEquals(1f, detailScrollProgress(0, height, height), 0f)
            assertEquals(1f, detailScrollProgress(0, height + 1, height), 0f)
        }
    }

    @Test fun pinnedActionsStayOpaqueAfterTheHeroLeavesTheList() {
        assertEquals(1f, detailScrollProgress(1, 0, 64), 0f)
        assertEquals(1f, detailScrollProgress(42, 0, 0), 0f)
    }
}
