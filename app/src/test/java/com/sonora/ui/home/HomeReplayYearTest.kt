package com.sonora.ui.home

import com.sonora.data.history.ReplayYear
import com.sonora.data.history.formatReplayPillLabel
import com.sonora.data.history.resolveHomeReplayYear
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeReplayYearTest {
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
