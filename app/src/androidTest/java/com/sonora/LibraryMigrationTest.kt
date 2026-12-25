package com.sonora

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.data.LibraryDatabase
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class LibraryMigrationTest {
    @Test fun upgradeBaselineCopy() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val snapshot = File(context.cacheDir, "qa-baseline-v6.db")
        assumeTrue("Supply a checkpointed v6 database in the test cache", snapshot.isFile)
        val name = "qa-migration.db"
        val tables = listOf("tracks", "folders", "favorites", "history", "playlists", "playlist_tracks", "playback_events", "cached_lyrics")
        context.deleteDatabase(name)
        try {
            val file = context.getDatabasePath(name)
            file.parentFile!!.mkdirs()
            snapshot.copyTo(file)
            val counts = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                assertEquals(6, db.version)
                tables.associateWith { table ->
                    db.rawQuery("SELECT COUNT(*) FROM $table", null).use { it.moveToFirst(); it.getLong(0) }
                }
            }
            val library = androidx.room.Room.databaseBuilder(context, LibraryDatabase::class.java, name)
                .addMigrations(*LibraryDatabase.MIGRATIONS).build()
            try {
                val db = library.openHelper.writableDatabase
                assertEquals(13, db.version)
                assertTrue(db.isDatabaseIntegrityOk)
                for ((table, count) in counts + ("ReadingOverride" to 0L)) {
                    db.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); assertEquals(table, count, it.getLong(0)) }
                }
            } finally {
                library.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
