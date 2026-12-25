package com.sonora.data

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.test.runTest

class PlaylistTrackMatcherTest {
    private fun track(title: String = "Song", artist: String = "Artist", duration: Long = 180000) =
        Track(title + artist + duration, "ytm://watch/test", title, artist, "Album", duration, null, null)

    @Test fun reusesLocalIndexAndSuccessfulLookupsWithoutLosingPlaylistPositions() = runTest {
        val exact = track()
        val matches = ImportMatches(listOf(exact, track(title = "Song (Live)")))
        val row = ImportedPlaylistTrackEntity(playlistId = "list", positionIndex = 0, title = "Song", artist = "Artist",
            durationMs = 180000, normalizedKey = "song")
        val local = matches.resolve(row) { error("Local match should skip the network") }
        assertTrue(local.local)
        assertEquals(exact, local.track)
        val missing = row.copy(title = "Other", positionIndex = 1)
        assertNull(matches.resolve(missing) { null }.track)
        val repeated = matches.resolve(missing.copy(positionIndex = 2)) { error("Already searched") }
        assertEquals(2, repeated.metadata.positionIndex)
        assertNull(repeated.track)
        val longer = missing.copy(durationMs = 300000)
        val alternate = track("Other", duration = 300000)
        assertEquals(alternate, matches.resolve(longer) { alternate }.track)
        assertEquals(alternate, matches.resolve(longer) { error("Already found") }.track)
    }

    @Test fun transientFailuresAreNotCached() = runTest {
        val row = ImportedPlaylistTrackEntity(playlistId = "list", positionIndex = 0, title = "Song", artist = "Artist",
            durationMs = 180000, normalizedKey = "song")
        val matches = ImportMatches(emptyList())
        assertTrue(runCatching { matches.resolve(row) { error("offline") } }.isFailure)
        assertEquals(track(), matches.resolve(row) { track() }.track)
    }

    @Test fun normalizesAccentsPunctuationAndOfficialLabels() {
        assertEquals("cafe deja vu", PlaylistTrackMatcher.normalize("  CAFÉ — Déjà Vu (Official Audio)  "))
        assertEquals("song", PlaylistTrackMatcher.normalize("Song [Official Music Video]"))
    }

    @Test fun prefersArtistAndDurationOverBadVersions() {
        val exact = track(duration = 180100)
        val candidates = listOf(track("Song (Remix)"), track("Song cover"), track(artist = "Other"),
            track(duration = 210000), track(duration = 184900), exact).map { it to true }
        assertEquals(exact, PlaylistTrackMatcher.best("Song", "Artist", 180000, candidates))
    }

    @Test fun unwantedVersionsAndWrongArtistAreRejected() {
        listOf("Song (Live)", "Song (Sped Up)", "Song (Slowed)", "Song Karaoke").forEach {
            assertEquals(0.0, PlaylistTrackMatcher.score("Song", "Artist", 180000, track(it)), 0.0)
        }
        assertEquals(0.0, PlaylistTrackMatcher.score("Song", "Artist", 180000, track(artist = "Someone else")), 0.0)
    }

    @Test fun officialAudioWinsEquivalentResultsAndTopicSuffixIsIgnored() {
        val official = track(artist = "Artist - Topic")
        val video = track()
        assertEquals(official, PlaylistTrackMatcher.best("Song", "Artist", 180000, listOf(video to false, official to true)))
    }

    @Test fun durationToleranceIsFiveSecondsAndUnknownDurationIsConservative() {
        assertTrue(PlaylistTrackMatcher.score("Song", "Artist", 180000, track(duration = 184999)) > 0)
        assertEquals(0.0, PlaylistTrackMatcher.score("Song", "Artist", 180000, track(duration = 185001)), 0.0)
        assertNotNull(PlaylistTrackMatcher.best("Song", "Artist", 0, listOf(track() to true)))
    }
}
