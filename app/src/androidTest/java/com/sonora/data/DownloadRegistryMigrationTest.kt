package com.sonora.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DownloadRegistryMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), LibraryDatabase::class.java)

    @Test fun localSongsPlaylistsAndFavoritesSurviveVersion10And11Upgrade() {
        for (version in listOf(10, 11)) {
            val name = "download-upgrade-$version"
            helper.createDatabase(name, version).use { db ->
                val columns = db.query("PRAGMA table_info(tracks)").use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(1) to cursor.getString(2)) }
                }
                repeat(219) { index ->
                    val values = columns.map { (column, type) -> when (column) {
                        "id" -> "local-$index"
                        "uri" -> "content://preexisting/$index"
                        "folder" -> "content://local/tree/primary%3AMusic"
                        "isDownloaded" -> 1
                        else -> if (type == "INTEGER") 0 else ""
                    } }.toTypedArray<Any>()
                    db.execSQL("INSERT INTO tracks (" + columns.joinToString { it.first } + ") VALUES (" + columns.joinToString { "?" } + ")", values)
                }
                db.execSQL("INSERT INTO playlists(id,name,pinned) VALUES('mine','Keep me',1)")
                db.execSQL("INSERT INTO playlist_tracks(playlistId,trackId,position) VALUES('mine','local-0',0)")
                db.execSQL("INSERT INTO favorites(trackId) VALUES('local-0')")
            }
            helper.runMigrationsAndValidate(name, 12, true, *LibraryDatabase.MIGRATIONS).use { db ->
                fun count(sql: String): Int = db.query(sql).use { it.moveToFirst(); it.getInt(0) }
                assertEquals(219, count("SELECT COUNT(*) FROM tracks"))
                assertEquals(0, count("SELECT COUNT(*) FROM tracks WHERE isDownloaded = 1"))
                assertEquals(0, count("SELECT COUNT(*) FROM download_records"))
                assertEquals(1, count("SELECT COUNT(*) FROM playlists WHERE id = 'mine'"))
                assertEquals(1, count("SELECT COUNT(*) FROM playlist_tracks"))
                assertEquals(1, count("SELECT COUNT(*) FROM favorites"))
            }
        }
    }
}
