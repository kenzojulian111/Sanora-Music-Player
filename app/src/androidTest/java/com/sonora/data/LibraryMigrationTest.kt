package com.sonora.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LibraryMigrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    @get:Rule val helper = MigrationTestHelper(instrumentation, LibraryDatabase::class.java)

    @Test fun twelveToThirteenKeepsHistoryAndBackfillsOnlyIndexedGenres() {
        val name = "replay-genre.db"
        helper.createDatabase(name, 12).use { db ->
            db.execSQL("""INSERT INTO tracks(id,uri,title,artist,album,durationMs,sampleRate,channelCount,
                folder,startFrame,pictureLength,totalSamples,fileSize,albumArtist,genre,modified)
                VALUES('local','file:test','Song','Artist','Album',120000,48000,2,'Music',0,0,0,0,'Artist','Jazz',0)""")
            for (id in listOf("local", "removed")) {
                db.execSQL("""INSERT INTO playback_events(eventId,trackId,playedAtEpochMs,listenedDurationMs,
                    hourOfDay,dateKey,title,artist,album,artworkUri)
                    VALUES(?,?,1000,35000,0,'1970-01-01','Song','Artist','Album',NULL)""", arrayOf(id, id))
            }
        }
        helper.runMigrationsAndValidate(name, 13, true, *LibraryDatabase.MIGRATIONS).use { db ->
            db.query("SELECT title,listenedDurationMs,genre FROM playback_events ORDER BY trackId").use { cursor ->
                assertEquals(2, cursor.count)
                for (genre in listOf("Jazz", "")) {
                    assertTrue(cursor.moveToNext())
                    assertEquals("Song", cursor.getString(0))
                    assertEquals(35000L, cursor.getLong(1))
                    assertEquals(genre, cursor.getString(2))
                }
            }
        }
    }

    @Test fun phaseZeroLibrarySurvivesImportMigration() {
        org.junit.Assume.assumeTrue(
            "Requires a local Room v7 snapshot",
            instrumentation.context.assets.list("phase0-db")?.contains("sonora-library.db") == true,
        )
        val context = instrumentation.targetContext
        val name = "phase0-migration-test.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        try {
            instrumentation.context.assets.open("phase0-db/sonora-library.db").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val before = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                assertEquals(7, db.version)
                snapshot { db.rawQuery(it, null) }
            }
            assertTrue(before.getValue("tracks").isNotEmpty())
            helper.runMigrationsAndValidate(name, 8, true, *LibraryDatabase.MIGRATIONS).use { db ->
                val after = snapshot { db.query(it) }
                before.forEach { (table, rows) -> assertEquals(table, rows, after[table]) }
                assertTrue(db.query("SELECT * FROM imported_playlists").use { it.count == 0 })
                assertTrue(db.query("SELECT * FROM imported_playlist_tracks").use { it.count == 0 })
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun snapshot(query: (String) -> Cursor) = listOf(
        "tracks", "folders", "history", "favorites", "playlists", "playlist_tracks",
        "playback_events", "cached_lyrics", "ReadingOverride", "AlbumEntity", "ArtistEntity",
    ).associateWith { table ->
        val order = when (table) {
            "AlbumEntity" -> "name, artist"
            "ArtistEntity" -> "name"
            else -> "rowid"
        }
        query("SELECT * FROM $table ORDER BY $order").use { cursor ->
            buildList<List<String?>> {
                while (cursor.moveToNext()) add(List(cursor.columnCount) { cursor.getString(it) })
            }
        }
    }
}
