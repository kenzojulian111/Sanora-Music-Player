package com.sonora.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.data.history.PlaybackHistoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LocalBackupStoreTest {
    @Test fun restoreConfirmedSnapshotAcrossRoomPreferencesAndLyrics() = runBlocking(Dispatchers.IO) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val temp = Files.createTempDirectory(app.cacheDir.toPath(), "qa-backup-").toFile()
        val names = mutableSetOf<String>()
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = temp
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val privateName = temp.name + "-" + name
                names.add(privateName)
                return app.getSharedPreferences(privateName, mode)
            }
        }
        val db = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
        try {
            val backups = LocalBackupStore(isolated, db)
            val settings = isolated.getSharedPreferences("sonora_playback_settings", Context.MODE_PRIVATE)
            val devices = isolated.getSharedPreferences("audio_devices", Context.MODE_PRIVATE)
            val retired = isolated.getSharedPreferences(LEGACY_EQ_SETTINGS, Context.MODE_PRIVATE)
            val lyrics = LyricsOverrideStore(isolated)
            val event = PlaybackHistoryEntity("play", "song", 1704067200000L, 50000L, 0, "2024-01-01",
                title = "Song", artist = "Artist", album = "Album", genre = "Jazz")
            val original = "[00:05]Original lyrics"
            db.history().put(event)
            db.library().addFavorite(FavoriteEntity("song"))
            settings.edit().putString("playerTheme", "Cassette")
                .putString("showReplayGainInfo", "old value").putString("cookie", "private").apply()
            devices.edit().putString("USB_DAC/unit/gain", "old mode")
                .putBoolean("USB_DAC/unit/dither", true).putBoolean("USB_DAC/unit/lock", true).apply()
            retired.edit().putString("opaque", "old payload").apply()
            lyrics.saveManualLyrics("song", original, "local:lrc")
            lyrics.setOffsetMs("song", -500L)
            val file = temp.resolve("backup.json")
            val uri = Uri.fromFile(file)
            backups.export(uri)
            assertFalse(file.readText().contains(LEGACY_EQ_SETTINGS))

            db.history().clearEvents()
            db.library().addFavorite(FavoriteEntity("replacement"))
            settings.edit().putString("playerTheme", "Vinyl")
                .putString("showReplayGainInfo", "retained value").putString("cookie", "retained private").apply()
            devices.edit().putString("USB_DAC/unit/gain", "retained mode")
                .putBoolean("USB_DAC/unit/dither", false).putBoolean("USB_DAC/unit/lock", false).apply()
            retired.edit().putString("opaque", "retained payload").apply()
            lyrics.saveManualLyrics("song", "[00:05]Changed", "manual:lrclib:1")
            lyrics.setOffsetMs("song", 250L)
            db.library().putCachedLyrics(CachedLyricsEntity("song", "local", "Changed", "stale", 1L))
            val pending = backups.preview(uri)
            assertEquals(BackupPreferences.files, pending.preferences.keys)
            assertFalse(pending.preferences.getValue("sonora_playback_settings").containsKey("showReplayGainInfo"))
            assertEquals(mapOf("USB_DAC/unit/lock" to true), pending.preferences.getValue("audio_devices"))
            assertTrue(db.history().allEvents().isEmpty())
            assertEquals("Vinyl", settings.getString("playerTheme", null))
            assertEquals(250L, lyrics.meta("song").offsetMs)
            check(file.delete()) // Confirmed restore must not read the external document again.
            backups.restore(pending)
            assertEquals(listOf(event), db.history().allEvents())
            assertEquals(listOf("song"), db.library().allFavorites())
            assertEquals("Cassette", settings.getString("playerTheme", null))
            assertEquals("retained value", settings.getString("showReplayGainInfo", null))
            assertEquals("retained private", settings.getString("cookie", null))
            assertEquals("retained mode", devices.getString("USB_DAC/unit/gain", null))
            assertFalse(devices.getBoolean("USB_DAC/unit/dither", true))
            assertTrue(devices.getBoolean("USB_DAC/unit/lock", false))
            assertEquals("retained payload", retired.getString("opaque", null))
            assertEquals(original, lyrics.readManualLyrics("song"))
            assertEquals(-500L, lyrics.meta("song").offsetMs)
            assertNull(db.library().cachedLyrics("song", "local"))
        } finally {
            db.close()
            names.forEach { app.deleteSharedPreferences(it) }
            temp.deleteRecursively()
        }
    }

    @Test fun failedPreferenceCommitRestoresRoomLyricsMetadataAndAllActiveSettings() = runBlocking(Dispatchers.IO) {
        BackupFixture().use { fixture ->
            val db = fixture.db
            val lyrics = LyricsOverrideStore(fixture.context)
            val event = PlaybackHistoryEntity("play", "song", 1704067200000L, 50000L, 0, "2024-01-01",
                title = "Local title", artist = "Artist", album = "Album", genre = "Jazz")
            val history = PlayHistoryEntity("song", 9, 450000, 1704067200000L)
            val playlist = PlaylistEntity("list", "Local list", pinned = true)
            val playlistTrack = PlaylistTrackEntity("list", "song", 0)
            val cached = CachedLyricsEntity("song", "local", "cached", "romanized", 1L)
            db.history().put(event)
            db.library().putHistory(listOf(history))
            db.library().putPlaylist(playlist)
            db.library().putPlaylistTrack(playlistTrack)
            db.library().addFavorite(FavoriteEntity("song"))
            db.library().putCachedLyrics(cached)
            fixture.prefs("sonora_playback_settings").edit().putString("playerTheme", "Cassette")
                .putString("cookie", "private").putString("showReplayGainInfo", "legacy").commit()
            fixture.prefs("sonora_display").edit().putInt("requested_hz", 60).putString("private", "display").commit()
            fixture.prefs("audio_devices").edit().putBoolean("USB_DAC/unit/lock", true)
                .putString("USB_DAC/unit/gain", "legacy").putBoolean("USB_DAC/unit/dither", true).commit()
            fixture.prefs("lyrics").edit().putString("readingMode", "Original").putString("private", "lyrics").commit()
            fixture.prefs(LEGACY_EQ_SETTINGS).edit().putString("opaque", "retained").commit()
            lyrics.saveManualLyrics("song", "[00:05]Original lyrics", "local:lrc")
            lyrics.setOffsetMs("song", -500L)
            val names = BackupPreferences.files + LEGACY_EQ_SETTINGS + "lyrics_cache_meta"
            val before = names.associateWith { fixture.prefs(it).all }
            val snapshot = LocalBackup(5, listOf(PlayHistoryEntity("replacement", 1, 31000, 5)),
                listOf(PlaylistEntity("new-list", "Replacement")),
                listOf(PlaylistTrackEntity("new-list", "replacement", 0)), listOf("replacement"),
                listOf(event.copy(eventId = "new-play", trackId = "replacement", title = "New title")),
                mapOf(
                    "sonora_playback_settings" to mapOf("playerTheme" to "Vinyl", "lockscreenOnWake" to true),
                    "sonora_display" to mapOf("requested_hz" to 120, "high_performance" to true),
                    "audio_devices" to mapOf("USB_DAC/unit/backend" to "AAudio"),
                    "lyrics" to mapOf("readingMode" to "Romaji")),
                listOf(SavedLyrics("song", "manual:lrclib:1", "[00:05]Replacement lyrics", 250L),
                    SavedLyrics("replacement", "none", null, 0L)))
            val pending = decodeBackup(snapshot.encode())
            fixture.failNextCommitFor = "audio_devices"
            val failure = try { fixture.backups.restore(pending); null } catch (failure: IllegalStateException) { failure }
            assertNotNull(failure)
            assertEquals("audio_devices", fixture.failedCommitFor)
            assertEquals(listOf(event), db.history().allEvents())
            assertEquals(listOf(history), db.library().allHistory())
            assertEquals(listOf(playlist), db.library().allPlaylists())
            assertEquals(listOf(playlistTrack), db.library().allPlaylistTracks())
            assertEquals(listOf("song"), db.library().allFavorites())
            assertEquals(cached, db.library().cachedLyrics("song", "local"))
            assertEquals("[00:05]Original lyrics", lyrics.readManualLyrics("song"))
            assertEquals(-500L, lyrics.meta("song").offsetMs)
            assertEquals("local:lrc", lyrics.meta("song").sourceId)
            assertEquals(setOf("song"), lyrics.overrideTrackIds())
            names.forEach { assertEquals(it, before.getValue(it), fixture.prefs(it).all) }
            assertFalse(fixture.temp.listFiles().orEmpty().any { it.name.startsWith("lyrics-import-") })
        }
    }

    @Test fun versionOneMergesWithoutReplacingRicherRowsPreferencesOrLyrics() = runBlocking(Dispatchers.IO) {
        BackupFixture().use { fixture ->
            val db = fixture.db
            val event = PlaybackHistoryEntity("play", "song", 1704067200000L, 50000L, 0, "2024-01-01",
                title = "Local title", artist = "Artist", album = "Album", genre = "Jazz")
            val history = PlayHistoryEntity("song", 9, 450000, 1704067200000L)
            val playlist = PlaylistEntity("list", "Local list", pinned = true)
            val track = PlaylistTrackEntity("list", "song", 0)
            db.history().put(event)
            db.library().putHistory(listOf(history))
            db.library().putPlaylist(playlist)
            db.library().putPlaylistTrack(track)
            db.library().addFavorite(FavoriteEntity("song"))
            fixture.prefs("sonora_playback_settings").edit().putString("playerTheme", "Cassette").commit()
            val lyrics = LyricsOverrideStore(fixture.context)
            lyrics.saveManualLyrics("song", "[00:05]Local lyrics", "local:lrc")
            lyrics.setOffsetMs("song", -500L)
            val legacy = decodeBackup("""{"format":"sonora-local-backup","version":1,"createdAt":5,
                "history":[{"trackId":"song","playCount":1,"totalListenedMs":1,"lastPlayedAt":5},
                    {"trackId":"new","playCount":1,"totalListenedMs":1,"lastPlayedAt":5}],
                "playlists":[{"id":"list","name":"Old name","pinned":false},
                    {"id":"new-list","name":"New list","pinned":false}],
                "playlistTracks":[{"playlistId":"list","trackId":"wrong","position":0},
                    {"playlistId":"new-list","trackId":"new","position":0}],
                "favorites":[{"trackId":"new"}],
                "playbackEvents":[{"eventId":"play","trackId":"song","playedAtEpochMs":1704067200000,
                    "listenedDurationMs":1,"hourOfDay":0,"dateKey":"2024-01-01"},
                    {"eventId":"new-play","trackId":"new","playedAtEpochMs":1704067200000,
                    "listenedDurationMs":1,"hourOfDay":0,"dateKey":"2024-01-01"}]}""")
            fixture.backups.restore(legacy)
            assertEquals(event, db.history().allEvents().single { it.eventId == "play" })
            assertEquals(setOf("play", "new-play"), db.history().allEvents().map { it.eventId }.toSet())
            assertEquals(history, db.library().allHistory().single { it.trackId == "song" })
            assertEquals(setOf("song", "new"), db.library().allHistory().map { it.trackId }.toSet())
            assertEquals(playlist, db.library().allPlaylists().single { it.id == "list" })
            assertEquals(setOf(track, PlaylistTrackEntity("new-list", "new", 0)), db.library().allPlaylistTracks().toSet())
            assertEquals(setOf("song", "new"), db.library().allFavorites().toSet())
            assertEquals("Cassette", fixture.prefs("sonora_playback_settings").getString("playerTheme", null))
            assertEquals("[00:05]Local lyrics", lyrics.readManualLyrics("song"))
            assertEquals(-500L, lyrics.meta("song").offsetMs)
        }
    }

    private class BackupFixture : AutoCloseable {
        private val app = InstrumentationRegistry.getInstrumentation().targetContext
        val temp: File = Files.createTempDirectory(app.cacheDir.toPath(), "qa-backup-").toFile()
        private val names = mutableSetOf<String>()
        var failNextCommitFor: String? = null
        var failedCommitFor: String? = null
        val context: Context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = temp
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val privateName = temp.name + "-" + name
                names.add(privateName)
                val delegate = app.getSharedPreferences(privateName, mode)
                return object : SharedPreferences by delegate {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = delegate.edit()
                        return object : SharedPreferences.Editor by editor {
                            override fun commit(): Boolean {
                                val result = editor.commit()
                                if (failNextCommitFor == name) {
                                    failNextCommitFor = null
                                    failedCommitFor = name
                                    return false
                                }
                                return result
                            }
                        }
                    }
                }
            }
        }
        val db: LibraryDatabase = Room.inMemoryDatabaseBuilder(app, LibraryDatabase::class.java).build()
        val backups = LocalBackupStore(context, db)
        fun prefs(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        override fun close() {
            db.close()
            names.forEach { app.deleteSharedPreferences(it) }
            temp.deleteRecursively()
        }
    }
}
