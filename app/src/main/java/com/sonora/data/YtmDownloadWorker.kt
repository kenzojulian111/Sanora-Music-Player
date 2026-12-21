package com.sonora.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.BackoffPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sonora.data.DOWNLOAD_WORK_TAG
import com.sonora.data.workDataForDownload
import com.sonora.ytm.YtmStreamResolver
import com.sonora.data.DOWNLOAD_WORK_TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.concurrent.TimeUnit

/** Saves the source stream byte-for-byte. It never decodes through the audio engine. */
class YtmDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo("Preparing download…", true)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val videoId = inputData.getString(KEY_VIDEO_ID)?.takeIf(String::isNotBlank) ?: return@withContext Result.failure()
        val title = inputData.getString(KEY_TITLE).orEmpty().ifBlank { "YouTube Music" }
        val artist = inputData.getString(KEY_ARTIST).orEmpty().ifBlank { "Unknown artist" }
        val album = inputData.getString(KEY_ALBUM).orEmpty().ifBlank { "YouTube Music" }
        val artUrl = inputData.getString(KEY_ARTWORK).orEmpty()
        val treeUri = inputData.getString(KEY_TREE_URI)?.takeIf(String::isNotBlank)?.let(Uri::parse)
        var outputUri: Uri? = null
        var bytesWritten = 0L
        try {
            setForeground(foregroundInfo("Connecting · $title", true))
            val extracted = YtmStreamResolver.extract(applicationContext, videoId)
                ?: return@withContext Result.retry()
            val extension = when {
                extracted.mimeType.contains("mp4", true) -> "m4a"
                extracted.mimeType.contains("ogg", true) -> "ogg"
                else -> "webm"
            }
            val mime = when (extension) { "m4a" -> "audio/mp4"; "ogg" -> "audio/ogg"; else -> "audio/webm" }
            val safe = title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(100).ifBlank { "track" }
            val displayName = "$safe-$videoId.$extension"
            outputUri = if (treeUri == null) createMediaStoreAudio(displayName, mime, title, artist, album) else createTreeAudio(treeUri, displayName, mime)
            val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
            val requestBuilder = Request.Builder().url(extracted.url).get()
            extracted.headers.forEach { (name, value) -> requestBuilder.header(name, value) }
            var total = 0L
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) error("Audio server returned ${response.code}")
                val body = response.body ?: error("Audio server returned an empty response")
                total = body.contentLength()
                applicationContext.contentResolver.openOutputStream(outputUri, "w")?.use { rawOut ->
                    BufferedInputStream(body.byteStream()).use { input ->
                        BufferedOutputStream(rawOut).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                copied += count
                                bytesWritten = copied
                                if (total > 0) {
                                    val percent = (copied * 100 / total).toInt().coerceIn(0, 100)
                                    setProgress(workDataOf(
                                        KEY_DOWNLOAD_STAGE to "DOWNLOADING",
                                        KEY_DOWNLOAD_PROGRESS to percent,
                                        KEY_DOWNLOAD_BYTES to copied,
                                        KEY_DOWNLOAD_TOTAL to total,
                                    ))
                                    if (percent % 5 == 0) setForeground(foregroundInfo("Downloading · $percent% · $title", true))
                                } else {
                                    setProgress(workDataOf(
                                        KEY_DOWNLOAD_STAGE to "DOWNLOADING",
                                        KEY_DOWNLOAD_PROGRESS to 0,
                                        KEY_DOWNLOAD_BYTES to copied,
                                        KEY_DOWNLOAD_TOTAL to 0,
                                    ))
                                }
                            }
                            output.flush()
                        }
                    }
                } ?: error("Cannot open the selected storage location")
            }
            if (treeUri == null && Build.VERSION.SDK_INT >= 29) {
                applicationContext.contentResolver.update(outputUri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            }
            val artworkUri = downloadArtwork(client, artUrl, treeUri, videoId)
            val id = if (treeUri == null) outputUri.lastPathSegment.orEmpty() else "ytm-download:$videoId"
            val track = Track(id, outputUri.toString(), title, artist, album, inputData.getLong(KEY_DURATION, 0L), mime,
                artworkUri?.toString(), folder = treeUri?.toString() ?: "Music/SONORA", fileSize = bytesWritten,
                genre = inputData.getString(KEY_GENRE).orEmpty())
            LibraryDatabase.get(applicationContext).library().put(listOf(TrackEntity.from(track)))
            setProgress(workDataOf(
                KEY_DOWNLOAD_STAGE to "COMPLETED",
                KEY_DOWNLOAD_PROGRESS to 100,
                KEY_DOWNLOAD_BYTES to bytesWritten,
                KEY_DOWNLOAD_TOTAL to total.coerceAtLeast(bytesWritten),
            ))
            showComplete(title)
            Result.success(workDataOf(KEY_URI to outputUri.toString(), KEY_PROGRESS to 100))
        } catch (cancelled: CancellationException) {
            outputUri?.let { runCatching { applicationContext.contentResolver.delete(it, null, null) } }
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "YTM download failed for $videoId", error)
            outputUri?.let { runCatching { applicationContext.contentResolver.delete(it, null, null) } }
            Result.failure(workDataOf(KEY_ERROR to (error.message ?: "Download failed").take(300)))
        }
    }

    private fun createMediaStoreAudio(name: String, mime: String, title: String, artist: String, album: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, artist)
            put(MediaStore.Audio.Media.ALBUM, album)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/SONORA/")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        return applicationContext.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create a file in Music/SONORA")
    }

    private fun createTreeAudio(tree: Uri, name: String, mime: String): Uri {
        val root = DocumentFile.fromTreeUri(applicationContext, tree) ?: error("The selected SD card folder is unavailable")
        val folder = root.findFile("SONORA") ?: root.createDirectory("SONORA") ?: error("Cannot create SONORA folder on SD card")
        folder.findFile(name)?.delete()
        return folder.createFile(mime, name)?.uri ?: error("Cannot create a file on SD card")
    }

    private fun downloadArtwork(client: OkHttpClient, url: String, tree: Uri?, id: String): Uri? {
        if (url.isBlank()) return null
        return runCatching {
            client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                if (body.contentLength() > 8 * 1024 * 1024) return null
                val name = "cover-$id.jpg"
                val uri = if (tree == null) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        if (Build.VERSION.SDK_INT >= 29) {
                            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/SONORA/")
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }
                    }
                    applicationContext.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                } else {
                    val root = DocumentFile.fromTreeUri(applicationContext, tree) ?: return null
                    val folder = root.findFile("SONORA") ?: root.createDirectory("SONORA") ?: return null
                    folder.findFile(name)?.delete()
                    folder.createFile("image/jpeg", name)?.uri
                } ?: return null
                applicationContext.contentResolver.openOutputStream(uri, "w")?.use { body.byteStream().copyTo(it) }
                    ?: return null
                if (tree == null && Build.VERSION.SDK_INT >= 29) {
                    applicationContext.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                }
                uri
            }
        }.getOrNull()
    }

    private fun foregroundInfo(message: String, ongoing: Boolean): ForegroundInfo {
        applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, "SONORA downloads", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val notification: Notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("SONORA · Download")
            .setContentText(message)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIFICATION_ID, notification)
    }

    private fun showComplete(title: String) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download complete")
            .setContentText(title)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID + videoNotificationId(title), notification)
    }

    companion object {
        const val KEY_VIDEO_ID = "video_id"
        const val KEY_TITLE = "title"
        const val KEY_ARTIST = "artist"
        const val KEY_ALBUM = "album"
        const val KEY_ARTWORK = "artwork"
        const val KEY_DURATION = "duration"
        const val KEY_GENRE = "genre"
        const val KEY_TREE_URI = "tree_uri"
        const val KEY_PROGRESS = "progress"
        const val KEY_ERROR = "error"
        const val KEY_URI = "uri"
        private const val CHANNEL_ID = "sonora-downloads"
        private const val NOTIFICATION_ID = 7100
        private const val TAG = "SonoraDownload"
        private fun videoNotificationId(value: String) = value.hashCode().and(0x7fff)

        fun enqueue(context: Context, track: Track) {
            val videoId = runCatching { Uri.parse(track.uri).lastPathSegment }.getOrNull()?.takeIf(String::isNotBlank) ?: return
            val tree = context.getSharedPreferences("sonora_downloads", Context.MODE_PRIVATE).getString("tree_uri", null)
            val request = OneTimeWorkRequestBuilder<YtmDownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(DOWNLOAD_WORK_TAG)
                .addTag("video:$videoId")
                .setInputData(Data.Builder()
                .putString(KEY_VIDEO_ID, videoId).putString(KEY_TITLE, track.title).putString(KEY_ARTIST, track.artist)
                .putString(KEY_ALBUM, track.album).putString(KEY_ARTWORK, track.artworkUri).putLong(KEY_DURATION, track.durationMs)
                .putString(KEY_GENRE, track.genre).putString(KEY_TREE_URI, tree).build()).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork("sonora-ytm-$videoId", ExistingWorkPolicy.KEEP, request)
        }
    }
}
