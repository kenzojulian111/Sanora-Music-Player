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
            val lyrics = LyricsOverrideStore(isolated)
            val event = PlaybackHistoryEntity("play", "song", 1704067200000L, 50000L, 0, "2024-01-01",
                title = "Song", artist = "Artist", album = "Album", genre = "Jazz")
            val original = "[00:05]Original lyrics"
            db.history().put(event)
            db.library().addFavorite(FavoriteEntity("song"))
            settings.edit().putString("playerTheme", "Cassette").apply()
            lyrics.saveManualLyrics("song", original, "local:lrc")
            lyrics.setOffsetMs("song", -500L)
            val file = temp.resolve("backup.json")
            val uri = Uri.fromFile(file)
            backups.export(uri)

            db.history().clearEvents()
            db.library().addFavorite(FavoriteEntity("replacement"))
            settings.edit().putString("playerTheme", "Vinyl").apply()
            lyrics.saveManualLyrics("song", "[00:05]Changed", "manual:lrclib:1")
            lyrics.setOffsetMs("song", 250L)
            db.library().putCachedLyrics(CachedLyricsEntity("song", "local", "Changed", "stale", 1L))
            val pending = backups.preview(uri)
            assertTrue(db.history().allEvents().isEmpty())
            assertEquals("Vinyl", settings.getString("playerTheme", null))
            assertEquals(250L, lyrics.meta("song").offsetMs)
            check(file.delete()) // Confirmed restore must not read the external document again.
            backups.restore(pending)
            assertEquals(listOf(event), db.history().allEvents())
            assertEquals(listOf("song"), db.library().allFavorites())
            assertEquals("Cassette", settings.getString("playerTheme", null))
            assertEquals(original, lyrics.readManualLyrics("song"))
            assertEquals(-500L, lyrics.meta("song").offsetMs)
            assertNull(db.library().cachedLyrics("song", "local"))
        } finally {
            db.close()
            names.forEach { app.deleteSharedPreferences(it) }
            temp.deleteRecursively()
        }
    }
}
