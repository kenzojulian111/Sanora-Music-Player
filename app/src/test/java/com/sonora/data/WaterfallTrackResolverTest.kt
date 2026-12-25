package com.sonora.data

import com.sonora.data.WaterfallTrackResolver.YtmCandidate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WaterfallTrackResolverTest {
    private val row = ImportedPlaylistTrackEntity(playlistId = "p", positionIndex = 0,
        title = "Sunshine", artist = "Cafe, Guest", normalizedKey = "sunshine|cafe",
        durationMs = 100000, isrc = "code")
    private val song = Track("local", "uri", "SUNSHINE", "Café", "", 103000, "audio/flac", null)

    @Test fun localSkipsFailingProviders() = runBlocking {
        var calls = 0
        val resolver = WaterfallTrackResolver(qobuz = { _, _ -> calls++; error("offline") },
            ytm = { calls++; throw SecurityException() })
        val result = resolver.resolve(row, listOf(song.copy(id = "mp3", mimeType = "audio/mpeg"), song))
        assertEquals("local", result.resolvedTargetId)
        assertEquals("LOCAL_FLAC", result.resolvedOrigin)
        assertEquals(0, calls)
        val missing = resolver.resolve(result, emptyList())
        assertNull(missing.resolvedTargetId)
        for (value in listOf("ERROR", "UNAUTH", "NO_SOURCE")) assertTrue(value in missing.resolutionTrace.orEmpty())
    }

    @Test fun exactStopsBeforeTitle() = runBlocking {
        val resolver = WaterfallTrackResolver(qobuz = { query, exact ->
            assertTrue(exact)
            assertEquals("code", query)
            listOf(song.copy(id = "exact", title = "Alternate"))
        }, ytm = { throw AssertionError() })
        assertEquals("exact", resolver.resolve(row, emptyList()).resolvedTargetId)
    }

    @Test fun titleRanksEligibleMatchesAfterIsrcMiss() = runBlocking {
        val calls = mutableListOf<String>()
        val resolver = WaterfallTrackResolver(qobuz = { query, exact ->
            calls.add(query)
            if (exact) emptyList() else listOf(song.copy(durationMs = 103001),
                song.copy(title = "Sunshin"), song.copy(id = "best"))
        })
        assertEquals("best", resolver.resolve(row, emptyList()).resolvedTargetId)
        assertEquals(listOf("code", "Sunshine Cafe"), calls)
    }

    @Test fun audioAndVideoWithStrictUnknownDuration() = runBlocking {
        // OMV is a playable source now (lagu + video), so the music-video
        // candidate wins the tie against the equally matching ATV one; the
        // unknown-duration ATV still needs near-perfect title+artist.
        val resolver = WaterfallTrackResolver(ytm = { listOf(
            YtmCandidate(song.copy(id = "omv", title = "Sunshin"), "OMV"),
            YtmCandidate(song.copy(title = "Sunshin", durationMs = 0), "ATV"),
            YtmCandidate(song.copy(id = "ok", title = "Sunshin"), "MUSIC_VIDEO_TYPE_ATV")) })
        assertEquals("omv", resolver.resolve(row, emptyList()).resolvedTargetId)
    }

    @Test fun cacheExpiresAtBoundaryAndRestartsLocally() = runBlocking {
        val day = 86400000L
        var time = 0L
        val resolver = WaterfallTrackResolver(now = { time })
        for (origin in listOf("QOBUZ_FLAC", "YTM_OPUS", "YTM_OMV", "LOCAL_FLAC")) {
            val cached = row.copy(resolvedOrigin = origin, resolvedTargetId = song.id, resolvedAtEpochMs = 0)
            time = (if (origin == "LOCAL_FLAC") 7 * day else day) - 1
            assertSame(cached, resolver.resolve(cached, listOf(song)))
            time++
            val refreshed = resolver.resolve(cached, listOf(song))
            assertEquals("LOCAL_FLAC", refreshed.resolvedOrigin)
            assertEquals(time, refreshed.resolvedAtEpochMs!!)
        }
    }

    @Test fun cachedImportDistinguishesMusicVideoFromArtTrack() = runBlocking {
        val base = com.sonora.ytm.YtmSong("testvideo01", row.title, row.artist, durationMs = row.durationMs)
        for ((type, origin) in listOf("ATV" to "YTM_OPUS", "OMV" to "YTM_OMV")) {
            val resolver = WaterfallTrackResolver(ytm = { listOf(YtmCandidate(base.copy(videoType = type).toTrack(), type)) })
            val result = resolver.resolve(row, emptyList())
            assertEquals(origin, result.resolvedOrigin)
            assertEquals("ytm:testvideo01", result.resolvedTargetId)
        }
    }
}
