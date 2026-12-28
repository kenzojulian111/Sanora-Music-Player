package com.sonora.ui.library

import com.sonora.data.PlayHistoryEntity
import com.sonora.data.Track
import com.sonora.data.history.PlaybackHistoryEntity
import com.sonora.data.history.ReplayAnalytics
import com.sonora.data.history.resolveCover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtworkResolverTest {
    private fun track(id: String, artist: String, art: String?) = Track(
        id = id, uri = "content://media/$id", title = "Song $id", artist = artist,
        album = "Album", durationMs = 200_000, mimeType = "audio/flac", artworkUri = art,
        folder = "Local",
    )

    private fun hist(id: String, plays: Long) =
        PlayHistoryEntity(trackId = id, playCount = plays, totalListenedMs = plays * 30_000L, lastPlayedAt = 0)

    @Test fun localArtworkUsedDirectly() {
        val insights = listeningInsights(
            listOf(track("t1", "ReoNa", "content://art/1")),
            listOf(hist("t1", 5)),
        )
        assertEquals("content://art/1", insights.song?.track?.artworkUri)
        assertEquals("content://art/1", insights.artist?.track?.artworkUri)
    }

    @Test fun streamedRegisteredRowResolvesRemoteArtwork() {
        val streamed = track("y1", "Aiobahn +81, DEMONDICE", "https://img.example/1").copy(folder = "Streamed")
        val insights = listeningInsights(listOf(streamed), listOf(hist("y1", 9)))
        assertEquals("Aiobahn +81, DEMONDICE", insights.artist?.name)
        assertEquals("https://img.example/1", insights.artist?.track?.artworkUri)
    }

    @Test fun multiArtistCoverFallsBackToCoveredTrackInGroup() {
        val bare = track("t1", "Aiobahn +81, DEMONDICE", null)
        val covered = track("t2", "Aiobahn +81, DEMONDICE", "content://art/2")
        val insights = listeningInsights(listOf(bare, covered), listOf(hist("t1", 3), hist("t2", 1)))
        assertEquals("Aiobahn +81, DEMONDICE", insights.artist?.name)
        assertEquals(4L, insights.artist?.plays)
        assertEquals("content://art/2", insights.artist?.track?.artworkUri)
    }

    @Test fun noArtworkAnywhereReturnsNullForVinylFallback() {
        val insights = listeningInsights(listOf(track("t1", "ReoNa", null)), listOf(hist("t1", 2)))
        assertNull(insights.artist?.track?.artworkUri)
        assertNull(insights.album?.track?.artworkUri)
    }
}

class ReplayArtworkResolverTest {
    private fun event(id: String, trackId: String, artist: String, art: String?, at: Long) =
        PlaybackHistoryEntity(
            eventId = id, trackId = trackId, playedAtEpochMs = at, listenedDurationMs = 60_000,
            hourOfDay = 12, dateKey = "2026-01-01", title = "Song $trackId", artist = artist,
            album = "Album", artworkUri = art,
        )

    @Test fun streamedHistoryResolvesArtworkWithoutLocalRow() {
        val summary = ReplayAnalytics.calculate(
            listOf(event("e2", "y2", "Aiobahn +81, DEMONDICE", "https://img.example/2", 2000)),
            emptyList(),
        )
        assertEquals("https://img.example/2", summary.artists.firstOrNull()?.track?.artworkUri)
    }

    @Test fun artistArtworkUpgradesToLaterCoveredTrack() {
        val summary = ReplayAnalytics.calculate(
            listOf(
                event("e1", "y1", "Aiobahn +81, DEMONDICE", null, 1000),
                event("e2", "y2", "Aiobahn +81, DEMONDICE", "https://img.example/2", 2000),
            ),
            emptyList(),
        )
        val artist = summary.artists.firstOrNull()
        assertEquals("Aiobahn +81, DEMONDICE", artist?.name)
        assertEquals("https://img.example/2", artist?.track?.artworkUri)
    }

    @Test fun albumArtworkFallsBackToCoveredTrackOfAlbum() {
        val summary = ReplayAnalytics.calculate(
            listOf(
                event("e1", "y1", "ReoNa", null, 1000),
                event("e2", "y2", "ReoNa", "https://img.example/alb", 2000),
            ),
            emptyList(),
        )
        assertEquals("https://img.example/alb", summary.albums.firstOrNull()?.track?.artworkUri)
    }

    @Test fun trulyNoArtworkStaysNull() {
        val summary = ReplayAnalytics.calculate(
            listOf(event("e1", "y1", "ReoNa", null, 1000)),
            emptyList(),
        )
        assertNull(summary.artists.firstOrNull()?.track?.artworkUri)
        assertNull(summary.albums.firstOrNull()?.track?.artworkUri)
    }

    @Test fun localThenSnapshotThenCachedVideoOnDecodeFailure() {
        val id = "ytm:Abc_123-xyz"
        val local = Track(id, "file:///song", "Song", "JVKE", "Album", 0, null, "content://art/1")
        val row = event("e", id, "JVKE", " https://example.org/history ", 1)
        val cache = mapOf(id to listOf("https://example.org/cache"))
        val rank = ReplayAnalytics.calculate(listOf(row), listOf(local), artworkCache = cache).songs.single()
        assertEquals("content://art/1", rank.resolveCover { it.artworkUri })
        assertEquals("https://example.org/history", rank.resolveCover { it.artworkUri?.takeIf { url -> url.startsWith("https") } })
        assertEquals("https://example.org/cache", rank.resolveCover { it.artworkUri?.takeIf { url -> url.endsWith("cache") } })
        assertNull(rank.resolveCover<String> { null })
        val blank = local.copy(artworkUri = " ")
        assertEquals("https://example.org/history", ReplayAnalytics.calculate(listOf(row), listOf(blank))
            .songs.single().resolveCover { it.artworkUri })
    }

    @Test fun historyOnlyStreamUsesStableIdAndNeverEntersLocalQueue() {
        val id = "ytm:Abc_123-xyz"
        val row = event("e", id, "Aiobahn +81, DEMONDICE", "", 1).copy(title = "DEMON'S SHOT")
        val cache = mapOf(id to listOf("https://example.org/cache"))
        val summary = ReplayAnalytics.calculate(listOf(row), emptyList(), artworkCache = cache)
        for (rank in summary.songs + summary.artists + summary.albums) {
            assertEquals("", rank.track?.uri)
            assertEquals("ytm://watch/Abc_123-xyz", rank.resolveCover { it.uri })
            assertEquals(listOf("https://example.org/cache", "https://i.ytimg.com/vi/Abc_123-xyz/hqdefault.jpg"),
                rank.artworkCandidates.map { it.artworkUri })
        }
    }

    @Test fun groupChoosesMostPlayedCoveredSongAndPreservesTotals() {
        val rows = listOf(null, "", "https://", "file:///less", "https://example.org/top", " ").mapIndexed { i, art ->
            event("e$i", "t${minOf(i, 4)}", "JVKE", art, i.toLong())
        }
        val result = ReplayAnalytics.calculate(rows, emptyList())
        assertEquals(6, result.plays)
        assertEquals(360_000L, result.listenedMs)
        assertEquals(5, result.distinctSongs)
        for (rank in result.artists + result.albums) {
            assertEquals(6, rank.plays)
            assertEquals(360_000L, rank.listenedMs)
            assertEquals(listOf("https://example.org/top", "file:///less"), rank.artworkCandidates.map { it.artworkUri })
        }
        assertNull(result.songs.first { it.track?.id == "t0" }.resolveCover { it.artworkUri })
    }

    @Test fun identicalTitlesDoNotMergeArtistOrSource() {
        val local = event("1", "local", "星街すいせい", "content://art/1", 1)
        val stream = local.copy(eventId = "2", trackId = "ytm:other", artist = "Hoshimachi Suisei", artworkUri = " ")
        val summary = ReplayAnalytics.calculate(listOf(local, stream), emptyList())
        assertEquals(2, summary.distinctSongs)
        assertEquals(2, summary.distinctArtists)
        assertEquals(2, summary.distinctAlbums)
        assertNull(summary.artists.single { it.name == stream.artist }.resolveCover { it.artworkUri })
    }
}
