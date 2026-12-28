package com.sonora.ui.replay

import com.sonora.data.DownloadRecord
import com.sonora.data.Track
import com.sonora.data.history.PlaybackHistoryEntity
import com.sonora.data.history.ReplayAnalytics
import com.sonora.data.history.ReplayLiveArtwork
import com.sonora.data.history.ReplayRank
import com.sonora.data.history.replayArtistPhotos
import com.sonora.data.history.ReplayRange
import com.sonora.data.history.resolveCover
import com.sonora.player.LibraryState
import com.sonora.player.replayStates
import com.sonora.ui.coverKey
import com.sonora.ytm.YtmSong
import com.sonora.ytm.YtmShelfItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayDownloadArtworkTest {
    private val saved = DownloadRecord("content://audio/42", "aB3dE5fG7hI", "42", "DEMON'S SHOT",
        "Artist", "Album", 180_000, "file:///private/cover.jpg", "audio/flac", "Downloads", 123)

    private fun replay(id: String, tracks: List<Track> = emptyList(), snapshot: String? = null) =
        ReplayAnalytics.calculate(
            listOf(PlaybackHistoryEntity("play", id, 1_767_268_800_000, 60_000, 12, "2026-01-01",
                saved.title, saved.artist, saved.album, snapshot)), tracks, year = 2026,
            downloads = listOf(saved))

    @Test fun blankStreamHistoryFindsDownloadedCoverByVideoIdWithoutCreatingAPlayableTrack() {
        val id = "ytm:${saved.videoId}"
        val summary = replay(id)
        for (rank in listOf(summary.songs.single(), summary.artists.single())) {
            assertEquals(saved.artworkUri, rank.artworkCandidates.first().artworkUri)
            assertEquals(id, rank.track?.id)
            assertEquals("", rank.track?.uri)
        }
    }

    @Test fun missingLocalArtworkTriesSnapshotThenSavedCopyWithoutChangingTrack() {
        val local = saved.track().copy(artworkUri = " ")
        val snapshot = "https://img.example/old-cover.jpg"
        val rank = replay(local.id, listOf(local), snapshot).songs.single()
        assertEquals(listOf(snapshot, saved.artworkUri, "https://i.ytimg.com/vi/${saved.videoId}/hqdefault.jpg"),
            rank.artworkCandidates.map { it.artworkUri })
        assertEquals(local, rank.track)
    }

    @Test fun topFiveWithEmptySnapshotsReuseLibraryAndStoryCoverKeys() {
        val download = saved.copy(artworkUri = null)
        val stream = YtmSong(saved.videoId, saved.title, saved.artist, artworkUrl = "https://img.example/top").toTrack()
        val fourth = download.track().copy(modified = 700L)
        val fifth = YtmSong("12345_abc-X", "Fifth", "Singer").toTrack()
        val embedded = download.copy(trackId = "99", videoId = fifth.id.removePrefix("ytm:"), uri = "content://audio/99")
        val indexed = embedded.track().copy(pictureOffset = 64L, pictureLength = 400, modified = 900L)
        val other = listOf("Second", "Third").map { stream.copy(id = it, title = it, artist = it, uri = "content://audio/$it") }
        val songs = listOf(stream) + other + listOf(fourth, fifth)
        val events = songs.flatMapIndexed { i, song ->
            List(5 - i) { j -> PlaybackHistoryEntity("$i-$j", song.id, 1_767_268_800_000, 60_000, 12, "2026-01-01",
                song.title, song.artist, song.album, artworkUri = " ") }
        }
        val summary = ReplayAnalytics.calculate(events, listOf(stream, fourth, indexed), 2026,
            downloads = listOf(download, embedded))
        assertEquals(songs.map { it.id }, summary.songs.map { it.track?.id })
        assertEquals(15, summary.plays)
        val hero = summary.songs.first()
        assertEquals(stream.coverKey(), hero.resolveCover { it.coverKey() })
        assertEquals(stream.coverKey(), summary.artists.first().resolveCover { it.coverKey() })
        assertEquals(stream.coverKey(), summary.songs[3].resolveCover { it.coverKey() })
        assertEquals(indexed.coverKey(), summary.songs[4].resolveCover { it.coverKey() })
        assertEquals(fourth, summary.songs[3].track)
        assertEquals("", summary.songs[4].track?.uri)
    }

    @Test fun failedLocalSourceTriesPlaylistKeyEvenWhenDownloadHasNoCover() {
        val download = saved.copy(artworkUri = "")
        val file = download.track().copy(artworkUri = "content://missing/cover")
        val remote = YtmSong(saved.videoId, saved.title, saved.artist, artworkUrl = "https://img.example/cache").toTrack()
        val event = PlaybackHistoryEntity("e", file.id, 0, 60_000, 0, "1970-01-01")
        val rank = ReplayAnalytics.calculate(listOf(event), listOf(file), 2026,
            mapOf(remote.id to listOf(" ", "https://", remote.artworkUri!!)), listOf(download)).songs.single()
        val attempts = mutableListOf<String>()
        val result = rank.resolveCover {
            attempts += it.coverKey()
            it.artworkUri?.takeIf { url -> url == remote.artworkUri }
        }
        assertEquals(remote.artworkUri, result)
        assertEquals(listOf(file.coverKey(), remote.coverKey()), attempts)
        assertNull(rank.resolveCover<String> { null })
    }

    @Test fun unusableArtworkDoesNotReachTheLoader() {
        val rank = replay("other", snapshot = "https://").songs.single()
        assertTrue(rank.artworkCandidates.isEmpty())
        assertNull(rank.resolveCover<String> { error("Invalid source") })
    }

    @Test fun queueArtworkRepairsHistoryOnlySongArtistAndAlbumWithoutChangingStats() {
        val queued = YtmSong(saved.videoId, "This Is What Autumn Feels Like", "JVKE", "Autumn",
            artworkUrl = "https://img.example/queue").toTrack().copy(modified = 17, durationMs = 210000)
        val first = PlaybackHistoryEntity("a", queued.id, 1, 12000, 12, "2026-01-01",
            queued.title, queued.artist, queued.album, "content://expired/42")
        val rows = listOf(first, first.copy(eventId = "b", artworkUri = " "),
            first.copy(eventId = "c", trackId = "local", artworkUri = null))
        val original = ReplayAnalytics.calculate(rows, emptyList())
        val live = ReplayLiveArtwork(listOf(queued))
        val summary = ReplayAnalytics.calculate(rows, emptyList(), liveArtwork = live)
        assertEquals(3, summary.plays)
        assertEquals(36000L, summary.listenedMs)
        assertEquals(2, summary.distinctSongs)
        fun withoutImages(ranks: List<ReplayRank>) = ranks.map { it.copy(artworkCandidates = emptyList()) }
        assertEquals(original.copy(songs = withoutImages(original.songs), artists = withoutImages(original.artists),
            albums = withoutImages(original.albums)), summary.copy(songs = withoutImages(summary.songs),
            artists = withoutImages(summary.artists), albums = withoutImages(summary.albums)))
        for (rank in listOf(summary.songs.first(), summary.artists.single(), summary.albums.single())) {
            assertEquals("content://expired/42", rank.artworkCandidates.first().artworkUri)
            assertEquals(queued.coverKey(), rank.resolveCover { it.coverKey().takeIf { key -> key == queued.coverKey() } })
            assertEquals("", rank.track?.uri)
        }
        assertTrue(summary.songs.last().artworkCandidates.isEmpty())
    }

    @Test fun artistAvatarDoesNotOverwriteCoverOrLeakAcrossNamesAndFallsBackToTheSong() {
        val item = YtmShelfItem("Hoshimachi Suisei", artworkUrl = "https://img.example/avatar", browseId = "UC1")
        val photos = replayArtistPhotos(listOf(item, item.copy(title = "JVKE", browseId = "MPRE1")))
        assertEquals(1, photos.size)
        assertTrue(replayArtistPhotos(listOf(item, item.copy(browseId = "UC2"))).isEmpty())
        val song = PlaybackHistoryEntity("a", "ytm:12345_abc-X", 1, 60000, 12, "2026-01-01",
            "だって僕は", item.title, "Album", " https://img.example/song ")
        val local = song.copy(eventId = "b", trackId = "local", artist = "星街すいせい", artworkUri = "file:///local.jpg")
        val summary = ReplayAnalytics.calculate(listOf(song, local), emptyList(), liveArtwork = ReplayLiveArtwork(artistPhotos = photos))
        assertEquals(2, summary.distinctArtists)
        assertEquals(2, summary.distinctAlbums)
        val artist = summary.artists.single { it.name == song.artist }
        assertEquals(item.artworkUrl, artist.resolveCover { it.artworkUri })
        assertEquals("https://img.example/song", artist.resolveCover { it.artworkUri?.takeUnless { uri -> uri == item.artworkUrl } })
        for (rank in summary.songs + summary.albums) {
            val expected = if (rank.track?.id == song.trackId) "https://img.example/song" else local.artworkUri
            assertEquals(expected, rank.resolveCover { it.artworkUri })
        }
    }

    @Test fun cachedStreamKeepsHomeKeyWhenTheIndexedTrackIsADownloadWithTheSameId() {
        val original = YtmSong(saved.videoId, saved.title, saved.artist, saved.album, artworkUrl = "https://img.example/home").toTrack()
        val file = saved.track().copy(id = original.id, modified = 42L, artworkUri = "content://deleted/art")
        val event = PlaybackHistoryEntity("e", file.id, 1, 60000, 0, "2026-01-01")
        val cached = ReplayAnalytics.calculate(listOf(event), listOf(file), artworkCache = mapOf(file.id to listOf(original.artworkUri!!)))
        val snapshot = ReplayAnalytics.calculate(listOf(event.copy(artworkUri = original.artworkUri)), listOf(file))
        for (result in listOf(cached, snapshot)) {
            for (rank in result.songs + result.artists + result.albums) {
                assertEquals(file.coverKey(), rank.artworkCandidates.first().coverKey())
                assertEquals(original.coverKey(), rank.artworkCandidates[1].coverKey())
                assertEquals(file, rank.track)
            }
        }
    }

    @Test fun queueRefreshMatchesByIdOnlyAndDoesNotRereadOrReclassifyEvents() = runTest {
        val queued = YtmSong(saved.videoId, saved.title, saved.artist, saved.album,
            artworkUrl = "https://img.example/stream").toTrack()
        val event = PlaybackHistoryEntity("e", queued.id, 1, 60_000, 0, "1970-01-01",
            queued.title, queued.artist, queued.album, " ")
        val live = MutableStateFlow(ReplayLiveArtwork(queue = listOf(queued.copy(id = "other"))))
        var queries = 0
        val states = replayStates(flowOf(ReplayRange.Lifetime), flowOf(Unit), flowOf(LibraryState()),
            flowOf(emptyMap()), query = { _, _ -> queries++; listOf(event) }, liveArtwork = live)
        val covers = mutableListOf<String?>()
        states.take(2).collect { state ->
            val summary = state.summary
            assertEquals(1, summary.plays)
            assertEquals(60_000L, summary.listenedMs)
            val song = summary.songs.single()
            assertEquals("", song.track?.uri)
            assertEquals(song.artworkCandidates, summary.artists.single().artworkCandidates)
            assertEquals(song.artworkCandidates, summary.albums.single().artworkCandidates)
            covers += song.resolveCover { it.artworkUri }
            live.value = ReplayLiveArtwork(queue = listOf(queued))
        }
        assertEquals(1, queries)
        assertEquals(listOf("https://i.ytimg.com/vi/${saved.videoId}/hqdefault.jpg", queued.artworkUri), covers)
    }

    @Test fun libraryScanRefreshesTheFirstCoverWithoutChangingThePeriodOrRequeryingHistory() = runTest {
        val library = MutableStateFlow(LibraryState())
        val event = PlaybackHistoryEntity("e", "ytm:${saved.videoId}", 0, 60_000, 0, "1970-01-01", saved.title)
        val indexed = saved.track().copy(modified = 71)
        var queries = 0
        val states = replayStates(flowOf(ReplayRange.Lifetime), flowOf(Unit), library, flowOf(emptyMap()),
            query = { _, _ -> queries++; listOf(event) })
        val covers = mutableListOf<String?>()
        states.take(2).collect { state ->
            assertEquals(ReplayRange.Lifetime, state.range)
            assertEquals(1, state.summary.plays)
            covers += state.summary.songs.single().resolveCover { it.coverKey() }
            library.value = LibraryState(tracks = listOf(indexed), downloads = listOf(saved))
        }
        assertEquals(1, queries)
        assertTrue(covers.first()!!.endsWith("/hqdefault.jpg"))
        assertEquals(indexed.coverKey(), covers.last())
    }
}
