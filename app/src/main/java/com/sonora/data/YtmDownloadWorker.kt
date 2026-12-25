package com.sonora.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import kotlinx.coroutines.ensureActive
import androidx.work.CoroutineWorker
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
import com.sonora.ytm.YtmStreamResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.concurrent.TimeUnit

/** Saves the compressed stream; Opus is remuxed to Ogg without decoding or re-encoding. */
class YtmDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo("Preparing download…", true)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val videoId = inputData.getString(KEY_VIDEO_ID)?.takeIf(String::isNotBlank) ?: return@withContext Result.failure()
        val savedDownload = LibraryDatabase.get(applicationContext).cache().downloadForVideo(videoId)
        if (savedDownload != null && runCatching {
            applicationContext.contentResolver.openFileDescriptor(Uri.parse(savedDownload.uri), "r")?.use { true } == true
        }.getOrDefault(false)) return@withContext Result.success(workDataOf(KEY_URI to savedDownload.uri, KEY_PROGRESS to 100))
        val title = inputData.getString(KEY_TITLE).orEmpty().ifBlank { "YouTube Music" }
        val artist = inputData.getString(KEY_ARTIST).orEmpty().ifBlank { "Unknown artist" }
        val album = inputData.getString(KEY_ALBUM).orEmpty().ifBlank { "YouTube Music" }
        val artUrl = inputData.getString(KEY_ARTWORK).orEmpty()
        val treeUri = inputData.getString(KEY_TREE_URI)?.takeIf(String::isNotBlank)?.let(Uri::parse)
        var outputUri: Uri? = null
        var bytesWritten = 0L
        var committed = false
        val temporary = java.io.File.createTempFile("sonora-download-", ".source", applicationContext.cacheDir)
        val opus = java.io.File.createTempFile("sonora-download-", ".opus", applicationContext.cacheDir)
        try {
            setForeground(foregroundInfo("Connecting · $title", true))
            val extracted = YtmStreamResolver.extract(applicationContext, videoId)
                ?: return@withContext Result.retry()
            val remuxOpus = extracted.mimeType.contains("opus", true) && Build.VERSION.SDK_INT >= 29
            val extension = when {
                remuxOpus -> "opus"
                extracted.mimeType.contains("mp4", true) -> "m4a"
                extracted.mimeType.contains("ogg", true) -> "ogg"
                else -> "webm"
            }
            val mime = when (extension) { "opus" -> "audio/ogg"; "m4a" -> "audio/mp4"; "ogg" -> "audio/ogg"; else -> "audio/webm" }
            val safe = title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(100).ifBlank { "track" }
            val displayName = "$safe-$videoId.$extension"
            val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
            val requestBuilder = Request.Builder().url(extracted.url).get()
            extracted.headers.forEach { (name, value) -> requestBuilder.header(name, value) }
            var total = 0L
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) error("Audio server returned ${response.code}")
                val body = response.body ?: error("Audio server returned an empty response")
                total = body.contentLength()
                temporary.outputStream().use { rawOut ->
                    BufferedInputStream(body.byteStream()).use { input ->
                        BufferedOutputStream(rawOut).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = 0L
                            var nextProgressAt = 0L
                            var notifiedBucket = 0
                            while (true) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                copied += count
                                bytesWritten = copied
                                // setProgress writes WorkManager's database. Stage changes bypass this throttle.
                                val now = SystemClock.elapsedRealtime()
                                if (now < nextProgressAt) continue
                                nextProgressAt = now + PROGRESS_INTERVAL_MS
                                val percent = if (total > 0) (copied * 100 / total).toInt().coerceIn(0, 100) else 0
                                setProgress(workDataOf(
                                    KEY_DOWNLOAD_STAGE to "DOWNLOADING",
                                    KEY_DOWNLOAD_PROGRESS to percent,
                                    KEY_DOWNLOAD_BYTES to copied,
                                    KEY_DOWNLOAD_TOTAL to total.coerceAtLeast(0L),
                                ))
                                if (percent / 5 > notifiedBucket) {
                                    notifiedBucket = percent / 5
                                    setForeground(foregroundInfo("Downloading · $percent% · $title", true))
                                }
                            }
                            output.flush()
                        }
                    }
                }
            }
            val saved = if (remuxOpus) {
                setProgress(workDataForDownload(DownloadStage.Remuxing, 100, bytesWritten, total))
                setForeground(foregroundInfo("Remuxing to .opus - $title", true))
                OpusDownloadRemuxer.remux(temporary, opus)
                opus
            } else temporary
            outputUri = if (treeUri == null) createMediaStoreAudio(displayName, mime, title, artist, album) else createTreeAudio(treeUri, displayName, mime)
            applicationContext.contentResolver.openOutputStream(outputUri, "w")?.use { output ->
                saved.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            } ?: error("Cannot write to the selected storage location")
            bytesWritten = saved.length()
            if (treeUri == null && Build.VERSION.SDK_INT >= 29) {
                applicationContext.contentResolver.update(outputUri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            }
            val artworkUri = downloadArtwork(client, artUrl, treeUri, videoId)
            val id = if (treeUri == null) outputUri.lastPathSegment.orEmpty() else outputUri.toString()
            val track = Track(id, outputUri.toString(), title, artist, album, inputData.getLong(KEY_DURATION, 0L), mime,
                artworkUri?.toString(), folder = treeUri?.toString() ?: DownloadStorage.RELATIVE_PATH.trimEnd('/'), fileSize = bytesWritten,
                genre = inputData.getString(KEY_GENRE).orEmpty(), isDownloaded = true)
            val db = LibraryDatabase.get(applicationContext)
            db.withTransaction {
                db.library().put(listOf(TrackEntity.from(track)))
                db.cache().putDownload(DownloadRecord(track.uri, videoId, track.id, title, artist, album,
                    track.durationMs, track.artworkUri, mime, track.folder, System.currentTimeMillis()))
            }
            committed = true
            setProgress(workDataOf(
                KEY_DOWNLOAD_STAGE to "COMPLETED",
                KEY_DOWNLOAD_PROGRESS to 100,
                KEY_DOWNLOAD_BYTES to bytesWritten,
                KEY_DOWNLOAD_TOTAL to total.coerceAtLeast(bytesWritten),
            ))
            runCatching { showComplete(title) }
            Result.success(workDataOf(KEY_URI to outputUri.toString(), KEY_PROGRESS to 100))
        } catch (cancelled: CancellationException) {
            if (!committed) outputUri?.let { uri -> runCatching { deleteOutput(uri) } }
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "YTM download failed for $videoId", error)
            if (!committed) outputUri?.let { uri -> runCatching { deleteOutput(uri) } }
            if (committed) Result.success(workDataOf(KEY_URI to outputUri.toString(), KEY_PROGRESS to 100))
            else Result.failure(workDataOf(KEY_ERROR to (error.message ?: "Download failed").take(300)))
        } finally {
            temporary.delete(); opus.delete()
        }
    }

    private fun deleteOutput(uri: Uri) {
        if (android.provider.DocumentsContract.isDocumentUri(applicationContext, uri))
            android.provider.DocumentsContract.deleteDocument(applicationContext.contentResolver, uri)
        else applicationContext.contentResolver.delete(uri, null, null)
    }

    private fun createMediaStoreAudio(name: String, mime: String, title: String, artist: String, album: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, mime)
            put(MediaStore.Audio.Media.TITLE, title)
            put(MediaStore.Audio.Media.ARTIST, artist)
            put(MediaStore.Audio.Media.ALBUM, album)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, DownloadStorage.RELATIVE_PATH)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            } else {
                val directory = java.io.File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "SONORA/Downloads")
                check(directory.isDirectory || directory.mkdirs()) { "Allow storage access or choose a custom folder in Downloads." }
                put(MediaStore.Audio.Media.DATA, java.io.File(directory, name).absolutePath)
            }
        }
        return applicationContext.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Cannot create a file in Music/SONORA/Downloads")
    }

    private fun createTreeAudio(tree: Uri, name: String, mime: String): Uri {
        val root = DocumentFile.fromTreeUri(applicationContext, tree) ?: error("The selected SD card folder is unavailable")
        val folder = root
        check(folder.canWrite()) { "The download folder is no longer writable. Choose it again in Downloads." }
        val file = folder.createFile(mime, name) ?: error("Cannot create a file in this folder")
        if (!name.endsWith(".opus")) return file.uri
        var result = file.uri
        try {
            if (file.name?.endsWith(".opus") != true) result = android.provider.DocumentsContract.renameDocument(applicationContext.contentResolver, result, name)
                ?: error("This folder provider cannot save the .opus extension. Choose another folder.")
            val actual = DocumentFile.fromSingleUri(applicationContext, result)?.name
            check(actual?.endsWith(".opus") == true) { "The folder provider changed the .opus extension. Choose another folder." }
            return result
        } catch (e: Exception) {
            runCatching { android.provider.DocumentsContract.deleteDocument(applicationContext.contentResolver, result) }
            throw e
        }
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
                            put(MediaStore.Images.Media.RELATIVE_PATH, DownloadStorage.RELATIVE_PATH)
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        }
                    }
                    applicationContext.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                } else {
                    val root = DocumentFile.fromTreeUri(applicationContext, tree) ?: return null
                    val folder = root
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
        private const val PROGRESS_INTERVAL_MS = 250L
        private const val NOTIFICATION_ID = 7100
        private const val TAG = "SonoraDownload"
        private fun videoNotificationId(value: String) = value.hashCode().and(0x7fff)

        fun enqueue(context: Context, track: Track, retry: Boolean = false) {
            val videoId = runCatching { Uri.parse(track.uri).lastPathSegment }.getOrNull()?.takeIf(String::isNotBlank) ?: return
            context.getSharedPreferences("sonora_download_jobs", Context.MODE_PRIVATE).edit()
                .putString(videoId, com.google.gson.Gson().toJson(track)).apply()
            DownloadTracker.get(context)
            val tree = DownloadStorage(context).tree
            val request = OneTimeWorkRequestBuilder<YtmDownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(DOWNLOAD_WORK_TAG)
                .addTag("video:$videoId")
                .setInputData(Data.Builder()
                .putString(KEY_VIDEO_ID, videoId).putString(KEY_TITLE, track.title).putString(KEY_ARTIST, track.artist)
                .putString(KEY_ALBUM, track.album).putString(KEY_ARTWORK, track.artworkUri).putLong(KEY_DURATION, track.durationMs)
                .putString(KEY_GENRE, track.genre).putString(KEY_TREE_URI, tree).build()).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork("sonora-ytm-$videoId", if (retry) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
        }
    }
}
