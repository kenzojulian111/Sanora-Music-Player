package com.sonora.data

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One MediaStore audio row plus where it lives, so SAF folders can shadow it. */
data class DeviceAudio(val track: Track, val volume: String, val relativePath: String)

class MediaStoreRepository(private val context: Context) {
    suspend fun scan(): List<DeviceAudio> = withContext(Dispatchers.IO) {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val modern = Build.VERSION.SDK_INT >= 29
        val columns = arrayOf(
            "_id", "title", "artist", "album", "duration", "mime_type", "album_id", "_size",
            MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.DATE_ADDED,
        ) + if (modern) {
            arrayOf(MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.VOLUME_NAME)
        } else {
            arrayOf(MediaStore.Audio.Media.DATA)
        }
        buildList {
            context.contentResolver.query(collection, columns, null, null, "title COLLATE NOCASE ASC")?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    val albumId = cursor.getLong(6)
                    val track = Track(
                        id.toString(), ContentUris.withAppendedId(collection, id).toString(),
                        cursor.getString(1)?.takeIf { it.isNotBlank() } ?: "Untitled",
                        cursor.getString(2) ?: "Unknown artist", cursor.getString(3) ?: "Unknown album",
                        cursor.getLong(4).coerceAtLeast(0), cursor.getString(5),
                        if (albumId > 0) "content://media/external/audio/albumart/$albumId" else null,
                        // DATE_MODIFIED is seconds; keep the same unit as the SAF
                        // scanner's COLUMN_LAST_MODIFIED (milliseconds).
                        fileSize = cursor.getLong(7), modified = cursor.getLong(8) * 1000,
                        addedAt = cursor.getLong(9) * 1000,
                    )
                    val volume: String
                    val relativePath: String
                    if (modern) {
                        volume = cursor.getString(10).orEmpty()
                        relativePath = cursor.getString(11).orEmpty()
                    } else {
                        val data = cursor.getString(10).orEmpty()
                        volume = "external_primary"
                        relativePath = data.substringAfter("/storage/emulated/0/", data).substringBeforeLast('/')
                    }
                    add(DeviceAudio(track, volume, relativePath))
                }
            } ?: error("MediaStore is unavailable. Please try again.")
        }
    }
}
