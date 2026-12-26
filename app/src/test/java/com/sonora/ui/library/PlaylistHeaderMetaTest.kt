package com.sonora.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistHeaderMetaTest {
    @Test fun ownerPresentSplitsEmbeddedCountWithoutDuplicatingIt() {
        assertEquals(
            listOf("Kenzo Julian (kenjo) · YouTube Music", "42 tracks"),
            playlistHeaderLines("Kenzo Julian (kenjo) • 42 tracks", "YouTube Music", 42),
        )
    }

    @Test fun singleTrackUsesSingularLabel() {
        assertEquals(
            listOf("Someone · YouTube Music", "1 track"),
            playlistHeaderLines("Someone • 1 track", "YouTube Music", 1),
        )
    }

    @Test fun missingSubtitleFallsBackToSourceAndCount() {
        assertEquals(
            listOf("YouTube Music · 7 tracks"),
            playlistHeaderLines(null, "YouTube Music", 7),
        )
        assertEquals(
            listOf("YouTube Music · 7 tracks"),
            playlistHeaderLines("   ", "YouTube Music", 7),
        )
    }

    @Test fun ownerEqualToSourceIsNotRepeated() {
        assertEquals(
            listOf("YouTube Music · 3 tracks"),
            playlistHeaderLines("YouTube Music • 3 tracks", "YouTube Music", 3),
        )
    }

    @Test fun blankOwnerSegmentFallsBack() {
        assertEquals(
            listOf("Local · 5 tracks"),
            playlistHeaderLines(" • 5 tracks", "Local", 5),
        )
    }
}
