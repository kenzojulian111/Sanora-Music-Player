package com.sonora.ui.library

import com.sonora.data.Track
import com.sonora.data.YtmPlaylistCache
import com.sonora.player.YtmBrowseUiState
import com.sonora.ytm.YtmSong
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistHeaderMetaTest {
    @Test fun ownerPresentSplitsEmbeddedCountWithoutDuplicatingIt() {
        assertEquals(
            listOf("Kenzo Julian (kenjo)", "YouTube Music · 42 tracks"),
            playlistHeaderLines("Kenzo Julian (kenjo) • 42 tracks", "YouTube Music", 42),
        )
    }

    @Test fun singleTrackUsesSingularLabel() {
        assertEquals(
            listOf("Someone", "YouTube Music · 1 track"),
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

    @Test fun standaloneCountsAndSourceAliasesAreNotOwners() {
        for (subtitle in listOf("42 tracks", "1 song • YouTube Music", "youtube music · 42 tracks",
            "YTM • 12 lagu", "YT Music • 1.2K songs", "12 songs • 1 hr")) {
            assertEquals(listOf("YouTube Music · 3 tracks"), playlistHeaderLines(subtitle, "YouTube Music", 3))
        }
    }

    @Test fun ytmHeaderKeepsOwnerOnceAndUsesTheLoadedSizeEvenWhenCachedCountIsStale() {
        val cache = YtmPlaylistCache("account", "VL1", "LOVE", null, "Playlist • LOVE · YTM • Kenjo • 42 tracks", 42)
        val loading = YtmBrowseUiState(loading = true)
        val expected = listOf("Kenjo", "YouTube Music · 42 tracks")
        assertEquals(expected, ytmHeaderLines("LOVE", loading, cache))
        assertEquals(expected, ytmHeaderLines("LOVE", YtmBrowseUiState(error = "offline"), cache))
        val loaded = YtmBrowseUiState(songs = listOf(YtmSong("id", "Song", "Artist")))
        assertEquals(listOf("Kenjo", "YouTube Music · 1 track"), ytmHeaderLines("LOVE", loaded, cache))
        assertEquals(listOf("Kenjo", "YouTube Music · 0 tracks"), ytmHeaderLines("LOVE", YtmBrowseUiState(), cache))
    }

    @Test fun noInventedZeroOrDuplicateProviderWhenWaitingForAPlaylist() {
        val loading = YtmBrowseUiState(loading = true)
        assertEquals(listOf("YouTube Music"), ytmHeaderLines("anak senja", loading, null))
        assertEquals(emptyList<String>(), ytmHeaderLines("YouTube Music", loading, null))
        assertEquals(listOf("YouTube Music · 5 tracks"),
            playlistHeaderLines("ANAK SENJA · 7 lagu", "YouTube Music", 5, "anak senja"))
    }

    private fun track(art: String?) = Track("id", "content://audio/1", "", "", "", 0, null, art)

    @Test fun spiralAlbumRetainsArtistDurationAndTechnicalFormat() {
        val song = track(null).copy(album = "spiral", albumArtist = "Artist", artist = "Guest",
            durationMs = 210_000, mimeType = "audio/flac", bitDepth = 24, sampleRate = 96_000)
        assertEquals(listOf("Artist", "1 track · 3m", "FLAC · 24-bit · 96 kHz"),
            collectionHeaderLines("spiral", listOf(song), isPlaylist = false))
        val tracks = listOf(song, song.copy(id = "2", sampleRate = 44_100))
        assertEquals(listOf("Artist", "2 tracks · 7m", "Mixed formats"),
            collectionHeaderLines("spiral", tracks, isPlaylist = false))
        assertEquals(listOf("Guest", "1 track · 3m", "CUE Album · FLAC · 24-bit · 96 kHz"),
            collectionHeaderLines("spiral", listOf(song.copy(albumArtist = "")), isPlaylist = false, cue = true))
        assertEquals(listOf("Imported from Spotify", "2 tracks · 7m"),
            collectionHeaderLines("Local", tracks, isPlaylist = true, origin = "Imported from Spotify"))
    }

    @Test fun playlistThumbnailWinsEvenBeforeTracksLoad() {
        val url = "https://example.org/cover.jpg"
        assertEquals(url, detailSources(url, emptyList(), true).single().artworkUri)
        assertEquals(url, detailSources(url, listOf(track("content://other")), true).single().artworkUri)
    }

    @Test fun missingThumbnailUsesAvailableArtOrBlack() {
        val cover = track("content://art/1")
        assertEquals(cover, detailSources(" ", listOf(track(null), cover), false).single())
        val embedded = track(null).copy(pictureOffset = 12, pictureLength = 40)
        assertEquals(embedded, detailSources(null, listOf(embedded), false).single())
        assertEquals("file:/covers/a%20b.jpg", detailSources("/covers/a b.jpg", emptyList(), true).single().artworkUri)
        assertEquals(emptyList<Track>(), detailSources(null, listOf(track("")), true))
    }

    @Test fun onlyPlaylistsUseFourDistinctTiles() {
        val songs = listOf(1, 1, 2, 3, 4, 5).map { track("https://example.org/$it") }
        assertEquals(4, detailSources(null, songs, true).size)
        assertEquals(1, detailSources(null, songs, false).size)
        assertEquals(1, detailSources(null, songs.take(4), true).size)
    }
}
