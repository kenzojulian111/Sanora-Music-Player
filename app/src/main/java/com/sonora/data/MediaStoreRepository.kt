package com.sonora.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MediaStoreRepository(private val context: Context) {
    suspend fun scan(): List<Track> = withContext(Dispatchers.IO) {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf("_id", "title", "artist", "album", "duration", "mime_type", "album_id", "_size", MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.DATE_ADDED)
        buildList {
            context.contentResolver.query(collection, columns, null, null, "title COLLATE NOCASE ASC")?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val albumId = cursor.getLong(6)
                    add(Track(id.toString(), ContentUris.withAppendedId(collection, id).toString(),
                        cursor.getString(1)?.takeIf { it.isNotBlank() } ?: "Untitled",
                        cursor.getString(2) ?: "Unknown artist", cursor.getString(3) ?: "Unknown album",
                        cursor.getLong(4).coerceAtLeast(0), cursor.getString(5),
                        if (albumId > 0) "content://media/external/audio/albumart/$albumId" else null,fileSize=cursor.getLong(7),modified=cursor.getLong(8),addedAt=cursor.getLong(9)*1000))
                }
            } ?: error("MediaStore is unavailable. Please try again.")
        }
    }
}
