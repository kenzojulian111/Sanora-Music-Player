package com.sonora.ui.home

import com.sonora.data.PlayHistoryEntity
import com.sonora.data.PlaylistEntity
import com.sonora.data.PlaylistTrackEntity
import com.sonora.data.Track
import com.sonora.player.LibraryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCollectionsTest {
    private val alpha = Track("a", "file:a", "Alpha", "Artist A", "Album A", 120_000, "audio/flac", null, fileSize = 1_000, genre = "Electronic", addedAt = 100)
    private val beta = Track("b", "file:b", "Beta", "Artist B", "Album B", 180_000, "audio/flac", null, fileSize = 2_000, genre = "Ambient", addedAt = 200)

    @Test fun recentlyPlayedAndMostPlayedComeFromRoomAggregates() {
        val state = LibraryState(tracks = listOf(alpha, beta), history = listOf(
            PlayHistoryEntity("a", 12, 600_000, 1_000), PlayHistoryEntity("b", 20, 900_000, 2_000),
        ))
        assertEquals(listOf("b", "a"), recentTracks(state).map { it.id })
        assertEquals(listOf("b", "a"), mostPlayedTracks(state).map { it.id })
    }

    @Test fun recentReleaseUsesPersistedImportTimeAndMoodUsesLocalTagsOrPlaylists() {
        val playlist = PlaylistEntity("late", "Late Night Favorites")
        val state = LibraryState(tracks = listOf(alpha, beta), playlists = listOf(playlist), playlistTracks = listOf(PlaylistTrackEntity("late", "a", 0)))
        assertEquals("b", recentRelease(state.tracks)?.id)
        assertEquals(listOf("a"), moodTracks(state, LocalMoods.single { it.name == "Energy" }).map { it.id })
        assertEquals(listOf("a"), moodTracks(state, LocalMoods.single { it.name == "Late Night" }).map { it.id })
    }

    @Test fun moodNamedLocalPlaylistsContributeOnlyTheirSavedTracks() {
        val state = LibraryState(tracks = listOf(alpha, beta), playlists = listOf(PlaylistEntity("chill", "Chill Evening")), playlistTracks = listOf(PlaylistTrackEntity("chill", "b", 0)))
        assertEquals(listOf("b"), moodTracks(state, LocalMoods.single { it.name == "Chill" }).map { it.id })
    }

    @Test fun topPicksPreferNamedArtAndUseTheActualHighResolutionTrack() {
        val unknown = alpha.copy(album = "Unknown album", addedAt = 999)
        val release = beta.copy(pictureLength = 512, bitDepth = 24, sampleRate = 96000)
        val other = alpha.copy(id = "hi", pictureLength = 256, bitDepth = 24, sampleRate = 192000)
        val tracks = listOf(unknown, release, alpha, other)
        assertEquals(release, recentRelease(tracks))
        assertEquals(other, spotlight(tracks, release))
        assertEquals(release, spotlight(listOf(unknown.copy(bitDepth = 24, sampleRate = 96000), release), release))
        assertEquals(unknown, recentRelease(listOf(unknown)))
        assertEquals(null, spotlight(listOf(alpha), alpha))
    }
}
