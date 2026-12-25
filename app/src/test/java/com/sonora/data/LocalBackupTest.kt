package com.sonora.data

import com.sonora.data.history.PlaybackHistoryEntity
import org.junit.Assert.*
import org.junit.Test

class LocalBackupTest {
    private val fixture = LocalBackup(
        createdAt = 1704067200000L,
        history = listOf(PlayHistoryEntity("song", 1, 31000, 1704067200000L)),
        playlists = listOf(PlaylistEntity("set", "Road trip", pinned = true)),
        playlistTracks = listOf(PlaylistTrackEntity("set", "song", 0)),
        favorites = listOf("song"),
        events = listOf(PlaybackHistoryEntity("entry", "song", 1704067200000L, 31000, 0,
            "2024-01-01", "夜空", "Artist", "Album", null, "Jazz")),
        preferences = mapOf(
            "sonora_playback_settings" to mapOf("playerTheme" to "Cassette", "animationSpeed" to .75f, "lockscreenOnWake" to true),
            "sonora_display" to mapOf("requested_hz" to 120, "high_performance" to true),
            "lyrics" to mapOf("delay:local:song" to -500, "readingMode" to "Romaji"),
            "audio_devices" to mapOf("USB_DAC/AB13X/backend" to "AAudio", "USB_DAC/AB13X/lock" to false),
            "equalizer_v1" to mapOf("11/port-22/slot" to 2, "11/port-22/on" to true,
                "11/port-22/2" to "Preamp: -2 dB\nFilter 1: ON PK Fc 200 Hz Gain 1 dB Q 1",
                "alias:12345678-1234-1234-1234-123456789012" to "11/port-22"),
        ),
        lyrics = listOf(SavedLyrics("song", "local:lrc", "[00:01]日本語\n[00:02]Again", 500L),
            SavedLyrics("stream", "none", null, 0L), SavedLyrics("auto", null, null, -500L)),
    )

    @Test fun roundTripPreservesSnapshotsEqDisplayAndStreamedOverrides() {
        assertEquals(fixture, decodeBackup(fixture.encode()))
        assertFalse(BackupPreferences.included("sonora_playback_settings", "cookie"))
        assertFalse(BackupPreferences.included("lyrics", "raw"))
        assertFalse(BackupPreferences.included("ytm_account", "refresh_token"))
    }

    @Test fun versionOneIsMergeOnlyAndMissingDataIsNotInterpretedAsEmpty() {
        val old = """{"format":"sonora-local-backup","version":1,"createdAt":5,"history":[],"playlists":[],
            "playlistTracks":[],"favorites":[{"trackId":"song"}],"playbackEvents":[{"eventId":"a","trackId":"song",
            "playedAtEpochMs":1704067200000,"listenedDurationMs":31000,"hourOfDay":0,"dateKey":"2024-01-01"}]}"""
        val legacy = decodeBackup(old)
        assertTrue(legacy.legacy)
        assertEquals(listOf("song"), legacy.favorites)
        assertEquals("", legacy.events.single().genre)
        assertThrows(Exception::class.java) { decodeBackup(old.replace("\"history\":[],", "")) }
    }

    @Test fun corruptionInvalidTypesAndUnsafeReplacementsFailBeforeConfirmation() {
        val json = fixture.encode()
        val malformed = listOf(
            json.dropLast(1), json + " garbage", json.replace("\"version\":2", "\"version\":9"),
            json.replace("\"offsetMs\":500", "\"offsetMs\":120001"),
            json.replace("\"pinned\":true", "\"pinned\":\"true\""),
            json.replace("\"hourOfDay\":0", "\"hourOfDay\":24"),
            json.replace("2024-01-01", "2024-02-31"), json.replace("-2 dB", "4 dB"),
            json.replace("audio_devices", "private_credentials"), json.replace("playerTheme", "accessToken"),
            fixture.copy(events = fixture.events + fixture.events).encode(),
            fixture.copy(playlists = emptyList()).encode(),
            fixture.copy(lyrics = listOf(SavedLyrics("song", "manual:lrclib:42", null, 0))).encode(),
        )
        malformed.forEach { text ->
            assertNotEquals(json, text)
            assertThrows(Exception::class.java) { decodeBackup(text) }
        }
    }
}
