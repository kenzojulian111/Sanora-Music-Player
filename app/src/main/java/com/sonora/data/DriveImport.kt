package com.sonora.data

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val DRIVE_DIRECTORY = "SONORA/GoogleDrive"
internal fun driveAuthority(authority: String?) = authority == "com.google.android.apps.docs.storage" ||
    authority == "com.google.android.apps.docs.storage.legacy"
internal fun Track.fromDrive() = uri.startsWith("drive://") ||
    (folder == DRIVE_DIRECTORY && id.startsWith("drive-import:") && uri.startsWith("file:/"))
internal fun List<Track>.driveAlbum() = any { it.fromDrive() }
internal fun sidecar(name: String) = name.substringBeforeLast('.').lowercase() in setOf("cover", "folder", "front") &&
    name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png")
internal fun driveIdentity(bytes: ByteArray) = "drive-import:" + bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
internal inline fun <T> driveCover(embedded: () -> T?, side: () -> T?): T? = embedded() ?: side()

internal data class ImportProgress(val total: Int = 0, val index: Int = 0, val added: Int = 0, val duplicates: Int = 0,
                                   val failed: Int = 0, val running: Boolean = true, val cancelled: Boolean = false)

/** Drive files are copied while the picker grant is live. Room stores only private local URIs. */
class DriveImport internal constructor(private val context: Context, private val scope: CoroutineScope) {
    private val status = MutableStateFlow<ImportProgress?>(null)
    internal val progress = status.asStateFlow()
    private var job: Job? = null
    private val directory = File(context.filesDir, DRIVE_DIRECTORY)
    private val dao = LibraryDatabase.get(context).library()
    private val scanner = FlacLibraryScanner(context)
    private val artwork = DownloadArtwork(context.filesDir)
    private val resolver = context.contentResolver
    private val extensions = setOf("flac", "mp3", "m4a", "wav", "wave", "ogg", "opus", "aac", "oga", "alac", "aif", "aiff", "wma")
    private data class Audio(val doc: DocumentFile, val name: String, val cover: Uri?, val album: String?)

    internal fun cancel() { job?.cancel() }
    internal fun dismiss() { if (status.value?.running != true) status.value = null }
    internal fun begin(uris: List<Uri>, tree: Boolean = false) {
        if (job?.isCompleted == false || uris.isEmpty()) return
        status.value = ImportProgress()
        job = scope.launch(Dispatchers.IO) {
            var progress = ImportProgress()
            try {
                val batch = mutableListOf<Audio>()
                val accepted = uris.distinct().filter { it.scheme == "content" && driveAuthority(it.authority) }
                var errors = uris.distinct().size - accepted.size
                val visited = hashSetOf<Uri>()
                suspend fun collect(files: List<DocumentFile>, album: String?, depth: Int) {
                    currentCoroutineContext().ensureActive()
                    val rows = files.map { it to it.name.orEmpty() }
                    val image = rows.firstOrNull { sidecar(it.second) }?.first?.uri
                    for ((doc,name) in rows) {
                        if (!visited.add(doc.uri)) continue
                        if (tree && doc.isDirectory) {
                            if (depth < 6) collect(doc.listFiles().toList(), name, depth+1) else errors++
                        } else if (name.substringAfterLast('.').lowercase() in extensions) batch += Audio(doc, name, image, album)
                        else if (!tree && !sidecar(name)) errors++
                    }
                }
                if (tree) {
                    val root = requireNotNull(DocumentFile.fromTreeUri(context, accepted.single()))
                    collect(root.listFiles().toList(), root.name, 0)
                } else collect(accepted.mapNotNull { DocumentFile.fromSingleUri(context, it) }, null, 0)
                progress = progress.copy(total=batch.size, failed=errors)
                check(directory.isDirectory || directory.mkdirs())
                batch.forEachIndexed { i, source ->
                    ensureActive()
                    progress = progress.copy(index=i+1)
                    status.value = progress
                    progress = try {
                        if (save(source)) progress.copy(added=progress.added+1) else progress.copy(duplicates=progress.duplicates+1)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { progress.copy(failed=progress.failed+1) }
                }
            } catch (e: CancellationException) {
                progress = progress.copy(cancelled=true)
                throw e
            } catch (_: Exception) { progress = progress.copy(failed=progress.failed+1) }
            finally { status.value = progress.copy(running=false) }
        }.also { task ->
            task.invokeOnCompletion { cause ->
                if (cause is CancellationException && status.value?.running == true) {
                    status.value = ImportProgress(running = false, cancelled = true)
                }
            }
        }
    }

    private suspend fun save(source: Audio): Boolean {
        val ext = source.name.substringAfterLast('.').lowercase()
        val tmp = File.createTempFile("incoming-", "." + ext, directory)
        var fresh: File? = null
        var image: File? = null
        var committed = false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val expected = source.doc.length()
            requireNotNull(resolver.openInputStream(source.doc.uri)).use { input ->
                tmp.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                    out.fd.sync()
                }
            }
            require(tmp.length() > 0 && (expected <= 0L || expected == tmp.length()))
            val id = driveIdentity(digest.digest())
            val previous = dao.trackById(id)
            val destination = File(directory, id.substringAfter(':') + "." + ext)
            val uri = Uri.fromFile(destination).toString()
            if (previous != null && File(Uri.parse(previous.uri).path.orEmpty()).isFile) {
                if (previous.artworkUri.isNullOrBlank() && previous.pictureLength <= 0 && source.cover != null) {
                    image = saveArt(uri) { resolver.openInputStream(source.cover) }
                    image?.let { file -> withContext(NonCancellable) {
                        dao.put(listOf(previous.copy(artworkUri=Uri.fromFile(file).toString())))
                        committed = true
                    } }
                }
                return false
            }
            val (base,picture) = metadata(tmp, source, id, uri)
            image = driveCover({ picture?.let { saveArt(uri) { it.inputStream() } } },
                { source.cover?.let { saveArt(uri) { resolver.openInputStream(it) } } })
            currentCoroutineContext().ensureActive()
            // The local index is observed by Albums. Publish only after both files exist.
            withContext(NonCancellable) {
                if (!destination.exists()) {
                    check(tmp.renameTo(destination))
                    fresh = destination
                }
                val track = base.copy(artworkUri=image?.let { Uri.fromFile(it).toString() })
                val row = scanner.inspect(track, destination.lastModified())
                dao.put(listOf(row))
                committed = true
            }
            return true
        } finally {
            tmp.delete()
            if (!committed) { fresh?.delete(); image?.delete() }
        }
    }

    private fun saveArt(uri: String, open: () -> InputStream?): File? = try {
        open()?.use { artwork.save(uri, it, -1L) }
    } catch (_: Exception) { null }

    private fun metadata(file: File, source: Audio, id: String, uri: String): Pair<Track, ByteArray?> {
        val info = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        try {
            info.setDataSource(file.path)
            extractor.setDataSource(file.path)
            val format = (0 until extractor.trackCount).asSequence().map(extractor::getTrackFormat)
                .first { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            fun tag(key: Int) = info.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
            fun number(key: String) = if (format.containsKey(key)) format.getInteger(key) else 0
            val title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: source.name.substringBeforeLast('.')
            val artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST) ?: "Unknown artist"
            val album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: source.album?.takeIf { it.isNotBlank() } ?: title
            val duration = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            require(duration > 0)
            val bits = if (Build.VERSION.SDK_INT >= 31) tag(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull() else null
            val base = Track(id, uri, title, artist, album, duration, format.getString(MediaFormat.KEY_MIME), null,
                sampleRate=number(MediaFormat.KEY_SAMPLE_RATE), bitDepth=bits?.takeIf { it > 0 }, channelCount=number(MediaFormat.KEY_CHANNEL_COUNT),
                folder=DRIVE_DIRECTORY, fileSize=file.length(), albumArtist=tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty(),
                trackNumber=tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.toIntOrNull(),
                genre=tag(MediaMetadataRetriever.METADATA_KEY_GENRE).orEmpty(), year=tag(MediaMetadataRetriever.METADATA_KEY_YEAR),
                addedAt=System.currentTimeMillis())
            return base to runCatching { info.embeddedPicture }.getOrNull()
        } finally { info.release(); extractor.release() }
    }
}
