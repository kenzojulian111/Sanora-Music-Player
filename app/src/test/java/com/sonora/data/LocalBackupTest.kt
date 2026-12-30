package com.sonora.data

import com.sonora.data.history.PlaybackHistoryEntity
import kotlinx.serialization.json.*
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
        ),
        lyrics = listOf(SavedLyrics("song", "local:lrc", "[00:01]日本語\n[00:02]Again", 500L),
            SavedLyrics("stream", "none", null, 0L), SavedLyrics("auto", null, null, -500L)),
    )

    @Test fun roundTripPreservesSnapshotsDisplayAndStreamedOverrides() {
        assertEquals(fixture, decodeBackup(fixture.encode()))
        assertEquals(setOf("sonora_playback_settings", "sonora_display", "audio_devices", "lyrics"),
            BackupPreferences.files)
        assertFalse(BackupPreferences.included("sonora_playback_settings", "cookie"))
        assertFalse(BackupPreferences.included("lyrics", "raw"))
        assertFalse(BackupPreferences.included("ytm_account", "refresh_token"))
        assertFalse(BackupPreferences.included(LEGACY_EQ_SETTINGS, "11/port-22/on"))
        assertFalse(BackupPreferences.included("sonora_playback_settings", "showReplayGainInfo"))
        assertFalse(BackupPreferences.included("audio_devices", "USB_DAC/AB13X/gain"))
        assertFalse(BackupPreferences.included("audio_devices", "USB_DAC/AB13X/dither"))
    }

    @Test fun oldVersionTwoIgnoresRetiredPayloadsAndReexportsOnlyActiveSettings() {
        val retiredPayloads = listOf(JsonNull, JsonPrimitive(7), JsonArray(listOf(JsonNull)),
            buildJsonObject { put("not-a-route", buildJsonObject { put("unparsed", true) }) })
        retiredPayloads.forEach { retired ->
            val text = settingsJson { settings ->
                settings + (LEGACY_EQ_SETTINGS to retired) + mapOf(
                    "sonora_playback_settings" to JsonObject(settings.getValue("sonora_playback_settings").jsonObject +
                        ("showReplayGainInfo" to JsonArray(listOf(JsonNull)))),
                    "audio_devices" to JsonObject(settings.getValue("audio_devices").jsonObject + mapOf(
                        "USB_DAC/AB13X/gain" to JsonPrimitive("retired-mode"),
                        "USB_DAC/AB13X/dither" to JsonNull)),
                )
            }
            val imported = decodeBackup(text)
            assertEquals(fixture, imported)
            assertEquals(fixture.encode(), imported.encode())
        }

        val withRetiredSettings = fixture.copy(preferences = fixture.preferences + mapOf(
            LEGACY_EQ_SETTINGS to mapOf("unparsed" to setOf("unsupported old payload")),
            "sonora_playback_settings" to fixture.preferences.getValue("sonora_playback_settings") +
                ("showReplayGainInfo" to "ignored"),
            "audio_devices" to fixture.preferences.getValue("audio_devices") + mapOf(
                "USB_DAC/AB13X/gain" to "retired-mode", "USB_DAC/AB13X/dither" to 9),
        ))
        assertEquals(fixture.encode(), withRetiredSettings.encode())
    }

    @Test fun versionTwoRejectsMissingUnknownAndInvalidActiveSettings() {
        BackupPreferences.files.forEach { file ->
            assertThrows(Exception::class.java) { decodeBackup(settingsJson { it - file }) }
            assertThrows(Exception::class.java) { fixture.copy(preferences = fixture.preferences - file).encode() }
            assertThrows(Exception::class.java) { decodeBackup(settingsJson { it + (file to JsonArray(emptyList())) }) }
        }
        assertThrows(Exception::class.java) {
            decodeBackup(settingsJson { it + ("private_credentials" to JsonObject(emptyMap())) })
        }
        assertThrows(Exception::class.java) {
            fixture.copy(preferences = fixture.preferences + ("private_credentials" to emptyMap())).encode()
        }

        val invalid = listOf(
            Triple("sonora_playback_settings", "accessToken", JsonPrimitive(true)),
            Triple("sonora_playback_settings", "playerTheme", JsonPrimitive("Unknown")),
            Triple("sonora_playback_settings", "animationSpeed", JsonPrimitive(3)),
            Triple("sonora_display", "unknown", JsonPrimitive(true)),
            Triple("sonora_display", "requested_hz", JsonPrimitive(-1)),
            Triple("audio_devices", "USB_DAC/AB13X/unknown", JsonPrimitive(false)),
            Triple("audio_devices", "USB_DAC/AB13X/backend", JsonPrimitive("Unknown")),
            Triple("audio_devices", "USB_DAC/AB13X/lock", JsonPrimitive("true")),
            Triple("lyrics", "raw", JsonPrimitive("private")),
            Triple("lyrics", "stretch:song", JsonPrimitive(2001)),
        )
        invalid.forEach { (file, key, value) ->
            assertThrows("$file/$key", Exception::class.java) {
                decodeBackup(settingsJson { it + (file to JsonObject(it.getValue(file).jsonObject + (key to value))) })
            }
            val primitive: Any = if (value.isString) value.content else value.booleanOrNull ?: value.int
            assertThrows("$file/$key", Exception::class.java) {
                fixture.copy(preferences = fixture.preferences +
                    (file to (fixture.preferences.getValue(file) + (key to primitive)))).encode()
            }
        }
    }

    private fun settingsJson(change: (JsonObject) -> Map<String, JsonElement>): String {
        val root = Json.parseToJsonElement(fixture.encode()).jsonObject
        return JsonObject(root + ("settings" to JsonObject(change(root.getValue("settings").jsonObject)))).toString()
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
            json.replace("2024-01-01", "2024-02-31"),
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
