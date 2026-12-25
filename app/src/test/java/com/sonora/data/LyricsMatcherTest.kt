package com.sonora.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    }
}
