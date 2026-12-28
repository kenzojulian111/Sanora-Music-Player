package com.sonora.ui.home

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.sonora.data.history.ReplayYear
import com.sonora.data.history.formatReplayPillLabel
import com.sonora.data.history.resolveHomeReplayYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HomeReplayYearTest {
    @Test fun badgeKeepsSemicircularEndsAcrossWidthsAndDensities() {
        assertSame(CircleShape, replayBadgeShape)
        assertEquals(34.dp, replayBadgeHeight)
        for (density in listOf(1f, 2.625f, 3f)) with(Density(density)) {
            val height = replayBadgeHeight.roundToPx().toFloat()
            for (width in listOf(100.dp, 124.dp, 152.dp)) for (direction in LayoutDirection.entries) {
                val size = Size(width.roundToPx().toFloat(), height)
                val outline = replayBadgeShape.createOutline(size, direction, this) as Outline.Rounded
                assertEquals(size, outline.bounds.size)
                with(outline.roundRect) {
                    for (radius in listOf(topLeftCornerRadius, topRightCornerRadius, bottomLeftCornerRadius, bottomRightCornerRadius)) {
                        assertEquals(CornerRadius(height / 2f), radius)
                    }
                }
            }
        }
    }

    @Test fun pillLabelFormatsTwoDigitYear() {
        assertEquals("REPLAY'26", formatReplayPillLabel(2026))
        assertEquals("REPLAY'27", formatReplayPillLabel(2027))
        assertEquals("REPLAY'09", formatReplayPillLabel(2009))
        assertEquals("REPLAY'30", formatReplayPillLabel(2030))
        assertEquals("REPLAY'26", ReplayYear(2026).pill)
    }

    @Test fun currentYearWithDataWins() {
        assertEquals(2026, resolveHomeReplayYear(2026, listOf(2026)))
        assertEquals(2027, resolveHomeReplayYear(2027, listOf(2026, 2027)))
    }

    @Test fun rolloverStaysOnLatestYearWithData() {
        assertEquals(2026, resolveHomeReplayYear(2027, listOf(2026)))
        assertEquals(2026, resolveHomeReplayYear(2027, listOf(2024, 2025, 2026)))
    }

    @Test fun emptyDatabaseFallsBackToCurrentYear() {
        assertEquals(2027, resolveHomeReplayYear(2027, emptyList()))
    }
}
