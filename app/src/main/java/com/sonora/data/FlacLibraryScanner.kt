package com.sonora.data

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.net.Uri
import android.provider.DocumentsContract as D
import android.util.Log
import androidx.room.withTransaction
import com.sonora.core.audio.FlacMetadataReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** SAF scanner. It stores document URIs and never converts them to filesystem paths. */
class FlacLibraryScanner(private val context: Context) {
    private val db = LibraryDatabase.get(context)
    private val dao = db.library()
    private val resolver = context.contentResolver

    private fun batch(old: Map<String, TrackEntity>) = ScanWriteBatch(
        old, { it.id }, { android.os.SystemClock.elapsedRealtime() }, { rows ->
            currentCoroutineContext().ensureActive()
            val started = android.os.SystemClock.elapsedRealtime()
            dao.put(rows)
            Log.i(TAG, "Persist rows=" + rows.size + " durationMs=" + (android.os.SystemClock.elapsedRealtime()-started))
        })

    private data class Document(val uri: Uri, val name: String, val size: Long, val modified: Long)

    suspend fun addFolder(uri: Uri) = withContext(Dispatchers.IO) {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val root = D.buildDocumentUriUsingTree(uri, D.getTreeDocumentId(uri))
        val name = resolver.query(root, arrayOf(D.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "Music folder"
        dao.putFolder(ScannedFolderEntity(uri.toString(), name))
    }

    suspend fun removeFolder(uri: String) = withContext(Dispatchers.IO) {
        db.withTransaction { dao.remove(dao.inFolder(uri).map { it.id }); dao.removeFolder(uri) }
        runCatching { resolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    suspend fun scan(includeMediaStore: Boolean, forceFull: Boolean = false, progress: suspend (String) -> Unit) = withContext(Dispatchers.IO) {
        if (includeMediaStore) scanMediaStore(progress, forceFull)
        dao.folders().forEach { folder ->
            currentCoroutineContext().ensureActive()
            progress("Scanning ${folder.name}")
            scanTree(folder, progress, forceFull)
        }
    }

    private suspend fun scanMediaStore(progress: suspend (String) -> Unit, forceFull: Boolean) {
        progress("Reading device audio")
        var readFailed = false
        val old = dao.inFolder(DEVICE_AUDIO_FOLDER).associateBy(TrackEntity::id)
        val discoveryAt = android.os.SystemClock.elapsedRealtime()
        // A folder the user also added through SAF is scanned below: index it
        // once, not as both a MediaStore row and a SAF document.
        val folders = dao.folders()
        val discovered = MediaStoreRepository(context).scan()
            .filterNot { coveredByFolder(it, folders) }
            .map { it.track }
        Log.i(TAG, "MediaStore discoveryMs=" + (android.os.SystemClock.elapsedRealtime()-discoveryAt) + " files=" + discovered.size)
        val writes = batch(old)
        val metadataAt = android.os.SystemClock.elapsedRealtime()
        val tracks = discovered.sortedBy {
            !forceFull && ScanCachePolicy.unchanged(old[it.id], it.modified, it.fileSize)
        }.mapIndexed { index, track ->
            currentCoroutineContext().ensureActive()
            progress("Device audio · ${index + 1}")
            val source = track.copy(folder = DEVICE_AUDIO_FOLDER)
            val cached = old[source.id]
            val row = if (!forceFull && ScanCachePolicy.unchanged(cached, source.modified, source.fileSize)) {
                cached!!.copy(addedAt = source.addedAt)
            } else {
                runCatching { inspect(source, source.modified) }.onFailure {
                    readFailed = true
                    Log.w(TAG, "Could not read metadata for ${source.uri}; retaining MediaStore fields", it)
                }.getOrElse { cached ?: TrackEntity.from(source) }
            }
            writes.add(row)
            row
        }
        writes.flush()
        Log.i(TAG, "MediaStore processingMs=" + (android.os.SystemClock.elapsedRealtime()-metadataAt))
        currentCoroutineContext().ensureActive()
        db.withTransaction {
            if (!readFailed) removeMissing(old.keys, tracks.mapTo(HashSet(), TrackEntity::id))
        }
    }

    private suspend fun scanTree(folder: ScannedFolderEntity, progress: suspend (String) -> Unit, forceFull: Boolean) {
        var readFailed = false
        val tree = folder.uri.toUri()
        val files = mutableListOf<Document>()

        suspend fun visit(documentId: String, depth: Int) {
            currentCoroutineContext().ensureActive()
            check(depth < MAX_FOLDER_DEPTH) { "Folder nesting exceeds $MAX_FOLDER_DEPTH levels" }
            val children = D.buildChildDocumentsUriUsingTree(tree, documentId)
            val cursor = resolver.query(
                children,
                arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME, D.Document.COLUMN_MIME_TYPE,
                    D.Document.COLUMN_SIZE, D.Document.COLUMN_LAST_MODIFIED),
                null, null, null,
            ) ?: error("Folder permission unavailable: ${folder.name}")
            cursor.use {
                while (it.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val id = it.getString(0)
                    if (it.getString(2) == D.Document.MIME_TYPE_DIR) {
                        visit(id, depth + 1)
                    } else {
                        files += Document(
                            D.buildDocumentUriUsingTree(tree, id), it.getString(1) ?: "",
                            it.getLong(3).coerceAtLeast(0), it.getLong(4).coerceAtLeast(0),
                        )
                    }
                }
            }
        }

        val discoveryAt = android.os.SystemClock.elapsedRealtime()
        visit(D.getTreeDocumentId(tree), 0)
        Log.i(TAG, "SAF discoveryMs=" + (android.os.SystemClock.elapsedRealtime()-discoveryAt) + " files=" + files.size)
        val old = dao.inFolder(folder.uri).associateBy(TrackEntity::id)
        val rows = mutableListOf<TrackEntity>()
        val writes = batch(old)
        val metadataAt = android.os.SystemClock.elapsedRealtime()
        val byParentAndName = files.associateBy { key(it.uri, it.name) }
        val audioFiles = files.filter { it.name.endsWith(".flac", ignoreCase = true) }.sortedBy {
            !forceFull && ScanCachePolicy.unchanged(old[it.uri.toString()], it.modified, it.size)
        }

        audioFiles.forEachIndexed { index, file ->
            currentCoroutineContext().ensureActive()
            progress("${folder.name} · FLAC ${index + 1}/${audioFiles.size}")
            val id = file.uri.toString()
            val cached = old[id]
            val base = if (!forceFull && ScanCachePolicy.unchanged(cached, file.modified, file.size)) {
                // A removed LRC falls back to the embedded lyrics cached separately.
                cached!!.copy(lyrics = cached.embeddedLyrics)
            } else {
                val fallback = Track(id, id, file.name.substringBeforeLast('.'), "Unknown artist", "Unknown album",
                    0, "audio/flac", null, folder = folder.uri, fileSize = file.size, modified = file.modified,
                    addedAt = cached?.addedAt?.takeIf { it > 0 } ?: System.currentTimeMillis())
                runCatching { inspect(fallback, file.modified) }.onFailure {
                    readFailed = true
                    Log.w(TAG, "Could not read FLAC metadata for $id", it)
                }.getOrElse { cached ?: TrackEntity.from(fallback) }
            }
            val sidecar = byParentAndName[key(file.uri, file.name.substringBeforeLast('.') + ".lrc")]
            val sidecarLyrics = sidecar?.let {
                runCatching { readText(it.uri).takeIf(LrcParser::accepts) }.onFailure { error -> readFailed = true; Log.w(TAG, "Could not read LRC ${it.uri}", error) }.getOrNull()
            }?.takeIf(String::isNotBlank)
            val row = base.copy(lyrics = base.embeddedLyrics?.takeIf { it.isNotBlank() } ?: sidecarLyrics)
            rows += row
            writes.add(row)
        }

        writes.flush()
        val sourceRows = rows.toList()
        files.filter { it.name.endsWith(".cue", ignoreCase = true) }.forEach { cue ->
            currentCoroutineContext().ensureActive()
            runCatching {
                val text = readText(cue.uri)
                val sourceFile = byParentAndName[key(cue.uri, CueParser.referencedFile(text))]
                    ?: error("CUE source file was not found beside ${cue.name}")
                require(sourceFile.name.endsWith(".flac", ignoreCase = true)) { "Only FLAC image CUE sheets are supported" }
                val source = sourceRows.firstOrNull { it.uri == sourceFile.uri.toString() }
                    ?: error("CUE source is not a valid FLAC item")
                val sheet = CueParser.parse(text, source.sampleRate, source.totalSamples)
                sheet.tracks.forEach { cueTrack ->
                    rows += source.copy(
                        id = "${cue.uri}#${cueTrack.number}",
                        title = cueTrack.title,
                        artist = cueTrack.performer.ifBlank { source.artist },
                        album = sheet.title.ifBlank { source.album },
                        albumArtist = sheet.performer.ifBlank { source.albumArtist },
                        startFrame = cueTrack.startFrame,
                        endFrame = cueTrack.endFrame,
                        durationMs = (cueTrack.endFrame - cueTrack.startFrame) * 1000 / source.sampleRate,
                        trackNumber = cueTrack.number,
                    )
                }
            }.onFailure { readFailed = true; Log.w(TAG, "Skipping invalid CUE ${cue.uri}", it) }
        }

        rows.forEach { writes.add(it) }
        writes.flush()
        Log.i(TAG, "SAF processingMs=" + (android.os.SystemClock.elapsedRealtime()-metadataAt))
        currentCoroutineContext().ensureActive()
        db.withTransaction {
            if (!readFailed) removeMissing(old.keys, rows.mapTo(HashSet(), TrackEntity::id))
        }
    }

    private fun key(uri: Uri, name: String): String = "${parent(uri)}|${name.lowercase(java.util.Locale.ROOT)}"
    private fun parent(uri: Uri): String = D.getDocumentId(uri).substringBeforeLast('/', "")

    private fun readText(uri: Uri): String {
        val stream = resolver.openInputStream(uri) ?: error("Cannot open sidecar: $uri")
        return stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_SIDECAR_BYTES) { "Sidecar exceeds $MAX_SIDECAR_BYTES bytes" }
                output.write(buffer, 0, count)
            }
            output.toString(Charsets.UTF_8.name())
        }
    }

    internal fun inspect(track: Track, modified: Long): TrackEntity {
        if (track.mimeType !in listOf("audio/flac", "audio/x-flac") && !track.uri.endsWith(".flac", true)) {
            return TrackEntity.from(track, modified)
        }
        val metadata = resolver.openInputStream(track.uri.toUri())?.use(FlacMetadataReader::read)
            ?: error("Cannot open FLAC stream: ${track.uri}")
        val source = metadata.source
        val embeddedLyrics = metadata.tag("LYRICS") ?: metadata.tag("UNSYNCEDLYRICS")
        val enriched = track.copy(
            title = metadata.tag("TITLE") ?: track.title,
            artist = metadata.tag("ARTIST") ?: track.artist,
            album = metadata.tag("ALBUM") ?: track.album,
            totalSamples = source.totalSamples, durationMs = source.durationMs, sampleRate = source.sampleRate,
            bitDepth = source.bitsPerSample, channelCount = source.channels, pictureOffset = metadata.pictureOffset,
            pictureLength = metadata.pictureLength, lyrics = embeddedLyrics,
            albumArtist = metadata.tag("ALBUMARTIST") ?: track.albumArtist,
            trackNumber = metadata.trackNumber, genre = metadata.tags["GENRE"]?.joinToString("; " ).orEmpty(),
            year = metadata.year, modified = modified, discNumber = metadata.discNumber, discTotal = metadata.discTotal,
            replayGainTrack = metadata.replayGainTrack, replayGainAlbum = metadata.replayGainAlbum,
        )
        return TrackEntity.from(enriched, modified, metadata.md5, metadata.replayGainTrack, metadata.replayGainAlbum, embeddedLyrics)
    }

    private suspend fun removeMissing(old: Set<String>, current: Set<String>) {
        val deleted = old - current
        if (deleted.isNotEmpty()) dao.remove(deleted.toList())
    }

    /**
     * True when a saved SAF tree already covers this MediaStore row, so the
     * file is indexed once (as a SAF document) instead of twice.
     */
    private fun coveredByFolder(entry: DeviceAudio, folders: List<ScannedFolderEntity>): Boolean {
        val relative = entry.relativePath.trim('/')
        for (folder in folders) {
            val tree = runCatching { D.getTreeDocumentId(folder.uri.toUri()) }.getOrNull() ?: continue
            val volume = tree.substringBefore(':', "").ifBlank { "primary" }
            val path = tree.substringAfter(':', "").trim('/')
            if (!sameVolume(volume, entry.volume)) continue
            if (path.isEmpty() || relative.equals(path, ignoreCase = true) ||
                relative.startsWith("$path/", ignoreCase = true)
            ) return true
        }
        return false
    }

    /** SAF says "primary" where MediaStore says "external_primary"; SD ids match loosely. */
    private fun sameVolume(saf: String, mediaStore: String): Boolean {
        if (saf.equals("primary", ignoreCase = true)) return mediaStore.equals("external_primary", ignoreCase = true)
        fun normalize(value: String) = value.filter(Char::isLetterOrDigit).uppercase()
        return normalize(saf) == normalize(mediaStore)
    }

    private companion object {
        const val TAG = "SonoraLibraryScan"
        const val DEVICE_AUDIO_FOLDER = "Device audio"
        const val MAX_FOLDER_DEPTH = 64
        const val MAX_SIDECAR_BYTES = 1024 * 1024
    }
}

/** A zero timestamp from a provider is treated as non-cacheable. */
internal object ScanCachePolicy {
    fun unchanged(cached: TrackEntity?, modified: Long, fileSize: Long): Boolean =
        cached != null && modified > 0 && cached.modified == modified && cached.fileSize == fileSize
}
