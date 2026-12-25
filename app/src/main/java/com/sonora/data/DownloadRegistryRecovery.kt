package com.sonora.data

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.flow.first

/** One-time upgrade evidence: successful worker outputs, downloader-specific IDs, or owned MediaStore files. */
internal suspend fun recoverDownloadRegistry(context: Context) {
    val db = LibraryDatabase.get(context)
    val rows = db.library().observeTracks().first()
    val existing = db.cache().downloads().flatMap { downloadUriAliases(context, it.uri) }.toMutableSet()
    suspend fun remember(track: Track, videoId: String) {
        val aliases = downloadUriAliases(context, track.uri)
        if (aliases.any { it in existing }) return
        db.cache().putDownload(DownloadRecord(track.uri, videoId, track.id, track.title, track.artist, track.album,
            track.durationMs, track.artworkUri, track.mimeType, track.folder, System.currentTimeMillis()))
        existing.addAll(aliases)
    }
    val infos = androidx.work.WorkManager.getInstance(context).getWorkInfosByTag(DOWNLOAD_WORK_TAG).get()
    infos.filter { it.state == androidx.work.WorkInfo.State.SUCCEEDED }.forEach { info ->
        val uri = info.outputData.getString(YtmDownloadWorker.KEY_URI)?.takeIf { it.isNotBlank() } ?: return@forEach
        val track = rows.firstOrNull { it.uri == uri } ?: return@forEach
        val videoId = info.tags.firstOrNull { it.startsWith("video:") }?.removePrefix("video:") ?: return@forEach
        remember(track.track(), videoId)
    }
    // This prefix was assigned exclusively by the old SAF downloader, never by a scan.
    rows.filter { it.id.startsWith("ytm-download:") }.forEach { row ->
        val videoId = row.id.removePrefix("ytm-download:")
        if (Regex("[A-Za-z0-9_-]{11}").matches(videoId) &&
            runCatching { DocumentFile.fromSingleUri(context, android.net.Uri.parse(row.uri))?.isFile == true }.getOrDefault(false))
            remember(row.track(), videoId)
    }
    if (Build.VERSION.SDK_INT < 29) return
    // A shared Music directory is insufficient. Require SONORA ownership AND the
    // downloader filename pattern AND its dedicated old/new SONORA subdirectory.
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val columns = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.RELATIVE_PATH)
    context.contentResolver.query(collection, columns,
        MediaStore.MediaColumns.OWNER_PACKAGE_NAME + " = ? AND " + MediaStore.MediaColumns.IS_PENDING + " = 0",
        arrayOf(context.packageName), null)?.use { cursor ->
        while (cursor.moveToNext()) {
            val folder = cursor.getString(7).orEmpty().trimEnd('/')
            if (folder != "Music/SONORA" && folder != DownloadStorage.RELATIVE_PATH.trimEnd('/')) continue
            val videoId = Regex("-([A-Za-z0-9_-]{11})[.](?:opus|ogg|webm|m4a)$").find(cursor.getString(1).orEmpty())
                ?.groupValues?.get(1) ?: continue
            val uri = ContentUris.withAppendedId(collection, cursor.getLong(0)).toString()
            val track = rows.firstOrNull { it.uri == uri }?.track() ?: Track(cursor.getLong(0).toString(), uri,
                cursor.getString(2).orEmpty(), cursor.getString(3).orEmpty(), cursor.getString(4).orEmpty(),
                cursor.getLong(5), cursor.getString(6), null, folder = folder)
            remember(track, videoId)
        }
    }
}
