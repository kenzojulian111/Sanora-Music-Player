package com.sonora.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsMatcherTest {
    @Test fun normalizesNoiseAndDetectsCovers() {
        assertEquals("GHOST", lyricsTitle("GHOST - Single", "星街すいせい"))
        assertEquals("Song", lyricsTitle("Song (feat. Guest) [Remastered]", "Artist"))
        assertEquals("Song", lyricsTitle("Song (TV Size)", "Artist"))
        assertTrue(detectCover("Idol (YOASOBI Cover)"))
        assertTrue(detectCover("GHOST 歌ってみた"))
        assertEquals("YOASOBI", extractOriginalArtist("Idol (YOASOBI Cover)", "Hoshimachi Suisei"))
        assertEquals("Original", extractOriginalArtist("Title / Original (Acoustic Ver.)", "Guest"))
        assertEquals("Original", extractOriginalArtist("Original - Title 歌ってみた", "Guest"))
        assertEquals("Title", lyricsTitle("Title / Original", "Guest"))
        assertEquals("Title", lyricsTitle("Title Acoustic Ver.", "Guest"))
        assertEquals("ghost", normalizeLyricsKey("ＧＨＯＳＴ"))
    }

    @Test fun searchOnlyDropsArtistForDetectedCoversAfterTryingOriginal() {
        val song = Track("id", "", "Title / Original", "Singer", "Album", 120_000L, null, null)
        val cover = LyricsLookup.fromTrack(song)
        assertEquals(listOf("Title Singer Album", "Title Singer", "Title Original", "Title"),
            cover.queries(true).map { it.terms })
        val studio = LyricsLookup.fromTrack(song.copy(title = "Title"))
        assertEquals(listOf("Title Singer"), studio.queries(false).map { it.terms })
        assertTrue(studio.copy(artist = "").queries(true).isEmpty())
        // Unknown duration still queries by title+artist (duration is a score signal, not a gate).
        assertEquals(listOf("Title Singer Album", "Title Singer"), studio.copy(durationMs = 0).queries(true).map { it.terms })
    }

    @Test fun albumAndArtistTakePrecedenceOverTimingAndSynchronization() {
        val lookup = LyricsLookup("Title", 180_000L, "Artist", "Album")
        val exact = LyricsCandidate("Title", "Artist feat. Guest", "Album", 188_000L, "album")
        val sameArtist = LyricsCandidate("Title", "Artist", "Single", 180_000L, "artist", synced = true)
        val otherArtist = LyricsCandidate("Title", "Another Artist", "Album", 180_000L, "other", synced = true)
        assertEquals("album", lookup.bestMatch(listOf(sameArtist, otherArtist, exact))?.candidate?.payload)
        assertEquals("artist", lookup.bestMatch(listOf(otherArtist, sameArtist))?.candidate?.payload)
        // Strong artist+album match with unknown candidate duration is accepted
        // (duration becomes a score penalty instead of a hard rejection).
        assertEquals("album", lookup.bestMatch(listOf(exact.copy(durationMs = null)))?.candidate?.payload)
    }

    @Test fun ghostRejectsWrongArtistCandidate() {
        val lookup = LyricsLookup(
            title = "GHOST",
            durationMs = 282_000L, // 4:42
            artist = "星街すいせい",
            isCover = false,
        )
        // Wrong artist (Justin Bieber), 2:33 (153s) -> must reject
        val wrong = evaluateLyricsCandidate("GHOST", "Justin Bieber", 153_000L, lookup, synced = true)
        assertFalse(wrong.accepted)

        // Wrong artist even within 6s -> non-cover ±4s gate must reject
        val closeWrong = evaluateLyricsCandidate("GHOST", "Justin Bieber", 288_000L, lookup, synced = true)
        assertFalse(closeWrong.accepted)
        val lead = LyricsCandidate("GHOST", "Another", "", 285_900L, "a", synced = true)
        val runner = LyricsCandidate("GHOST", "Unrelated", "", 286_100L, "b")
        // Runner is outside the ±4s gate while lead is inside it: clear margin, lead stands.
        assertEquals("a", lookup.bestMatch(listOf(lead, runner))?.candidate?.payload)
        assertNull(lookup.bestMatch(listOf(lead, runner.copy(durationMs = 285_900))))
        assertNull(lookup.bestMatch(listOf(runner)))
        val winner = lookup.bestMatch(listOf(lead.copy(durationMs = 286_000L), runner.copy(durationMs = 288_000L)))
        assertTrue(winner?.evaluation?.lowConfidence == true)
    }

    @Test fun artistMatchAcceptsWithin8sAndRejectsOver8s() {
        val lookup = LyricsLookup("GHOST", 282_000L, artist = "星街すいせい")
        assertTrue(evaluateLyricsCandidate("GHOST", "星街すいせい", 288_000L, lookup).accepted) // +6s
        assertFalse(evaluateLyricsCandidate("GHOST", "星街すいせい", 294_000L, lookup).accepted) // +12s
    }

    @Test fun coverWithin8sPassesWithLowConfidenceFlag() {
        val lookup = LyricsLookup("GHOST", 282_000L, artist = "Cover Singer", isCover = true)
        val eval = evaluateLyricsCandidate("GHOST", "星街すいせい", 289_000L, lookup)
        assertTrue(eval.accepted)
        assertTrue(eval.lowConfidence)
        val original = LyricsCandidate("GHOST", "星街すいせい", "", 274_000L, "[04:32]last")
        val other = original.copy(artist = "Other", durationMs = 282_000L, payload = "[04:31]other")
        val cover = lookup.copy(extractedOriginalArtist = original.artist)
        val result = cover.searchCatalog(search = { q ->
            if (q.artist == original.artist) listOf(original) else listOf(other)
        }) { it }
        assertTrue(result.lowConfidence)
        assertEquals(original.payload, result.raw)
        assertNull(cover.bestMatch(listOf(original.copy(durationMs = 290_001L))))
    }

    @Test fun biniFiltersByRecordingBeforeDownloadingAndValidatesTheDownloadedTiming() {
        val rows = biniCandidates(org.json.JSONArray("""
            [{"track_name":"GHOST","artist_name":"Wrong","duration_ms":282000,"lyricsUrl":"wrong"},
             {"track_name":"GHOST","artist_name":"星街すいせい","duration_ms":288000,"lyricsUrl":"correct"}]
        """))
        val lookup = LyricsLookup("GHOST", 282_000L, "星街すいせい", "Album")
        val result = lookup.searchCatalog(search = { rows }) { url ->
            assertEquals("correct", url)
            "[04:35]ok"
        }
        assertFalse(result.lowConfidence)
        assertTrue(runCatching { lookup.searchCatalog(search = { rows }) { "[04:40]late<04:58>" } }.isFailure)
        assertTrue(runCatching { lookup.searchCatalog(search = { rows.take(1) }) { "[00:00]early" } }.isFailure)
    }

    @Test fun lrcLastCueSanityChecks() {
        assertFalse(isLyricsCueSanityValid(lastCueMs = 200_000L, durationMs = 282_000L, strongArtistMatch = false))
        assertTrue(isLyricsCueSanityValid(lastCueMs = 200_000L, durationMs = 282_000L, strongArtistMatch = true))
        assertFalse(isLyricsCueSanityValid(lastCueMs = 305_000L, durationMs = 282_000L, strongArtistMatch = true))
        assertTrue(isLyricsCueSanityValid(lastCueMs = 278_000L, durationMs = 282_000L, strongArtistMatch = false))
    }

    @Test fun offsetConventionMatchesSpec() {
        // +500ms = lyrics slower/delayed -> effectivePosMs = positionMs - 500
        assertEquals(9_500L, effectiveLyricsPositionMs(10_000L, 500L))
        // -500ms = lyrics faster -> effectivePosMs = positionMs + 500
        assertEquals(10_500L, effectiveLyricsPositionMs(10_000L, -500L))
        // Clamped at 0
        assertEquals(0L, effectiveLyricsPositionMs(200L, 500L))
        val lines = LrcParser.parse("[00:01]first\n[00:10]second")
        assertEquals(0, LrcParser.activeIndex(lines, effectiveLyricsPositionMs(10_000L, 500L)))
        assertEquals(1, LrcParser.activeIndex(lines, effectiveLyricsPositionMs(9_500L, -500L)))
    }
}
