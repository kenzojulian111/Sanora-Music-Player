package com.sonora.ui.library

import com.sonora.data.PlayHistoryEntity
import com.sonora.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryInsightsTest {
    @Test fun listeningCardsRankTracksArtistsAndAlbumArtistUsingLocalPlaybackTotals() {
        val songs = listOf(
            Track("a", "file:a", "Alpha", "Singer", "Album", 1000, "audio/flac", null, albumArtist = "Ensemble"),
            Track("b", "file:b", "Beta", "Singer", "Other album", 1000, "audio/flac", null, albumArtist = "Ensemble"),
            Track("c", "file:c", "Gamma", "Guest", "Album", 1000, "audio/flac", null, albumArtist = "Ensemble"),
        )
        val result = listeningInsights(songs, listOf(
            PlayHistoryEntity("a", 4, 200_000, 1), PlayHistoryEntity("b", 5, 300_000, 2),
            PlayHistoryEntity("c", 7, 900_000, 3),
        ))
        assertEquals(1_400_000, result.listenedMs)
        assertEquals(16L, result.plays)
        assertEquals("Gamma", result.song?.name)
        assertEquals("Singer", result.artist?.name)
        assertEquals("Album", result.album?.name)
        assertEquals(11L, result.album?.plays)
        assertEquals(900_000L, result.song?.listenedMs)
        assertEquals(500_000L, result.artist?.listenedMs)
        assertEquals(1_100_000L, result.album?.listenedMs)
    }

    @Test fun missingLocalLibraryTracksHaveNoTopPickButHistoryTotalsRemainAvailable() {
        val result = listeningInsights(emptyList(), listOf(PlayHistoryEntity("removed", 2, 70_000, 1)))
        assertEquals(70_000, result.listenedMs)
        assertEquals(2L, result.plays)
        assertNull(result.song)
        assertNull(result.artist)
        assertNull(result.album)
    }
}
