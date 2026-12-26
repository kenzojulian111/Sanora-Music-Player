package com.sonora.data

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

private data class LegacyCover(val name: String, val size: Long, val document: Boolean)

private fun Context.legacyCover(record: DownloadRecord, uri: Uri): LegacyCover {
    val document = DocumentsContract.isDocumentUri(this, uri)
    if (document) {
        val folder = record.folder.toUri()
        val audio = record.uri.toUri()
        require(listOf(audio, uri).all {
            it.authority == folder.authority && DocumentsContract.getTreeDocumentId(it) == DocumentsContract.getTreeDocumentId(folder)
        })
        require(DocumentsContract.getDocumentId(audio) != DocumentsContract.getDocumentId(uri))
    } else {
        require(uri.toString().matches(Regex("content://media/external/images/media/[0-9]+")))
    }
    require(contentResolver.getType(uri)?.startsWith("image/") == true)
    val columns = mutableListOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    if (!document && Build.VERSION.SDK_INT >= 29) columns.add(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
    return checkNotNull(contentResolver.query(uri, columns.toTypedArray(), null, null, null)).use {
        check(it.moveToFirst() && it.count == 1)
        if (columns.size == 3) require(it.getString(2) == packageName)
        LegacyCover(it.getString(0), if (it.isNull(1)) -1 else it.getLong(1), document)
    }
}

private fun Context.rescanDeletedDocument(uri: Uri) {
    if (uri.authority != "com.android.externalstorage.documents") return
    val id = DocumentsContract.getDocumentId(uri)
    val volume = id.substringBefore(':')
    val root = if (volume == "primary") Environment.getExternalStorageDirectory() else {
        if (Build.VERSION.SDK_INT < 30) return
        getSystemService(StorageManager::class.java).storageVolumes.firstOrNull { it.uuid.equals(volume, true) }?.directory ?: return
    }
    val path = root.resolve(id.substringAfter(':')).canonicalFile
    if (path.toPath().startsWith(root.canonicalFile.toPath())) {
        MediaScannerConnection.scanFile(this, arrayOf(path.path), null, null)
    }
}

internal suspend fun migrateDownloadArtwork(context: Context): Set<String> {
    val db = LibraryDatabase.get(context)
    val dao = db.cache()
    val store = DownloadArtwork(context.filesDir)
    val prefs = context.getSharedPreferences("download_artwork", Context.MODE_PRIVATE)
    // Room's file URI is the completion marker. Never retry a delete against a possibly reused public URI.
    val pending = prefs.getStringSet("unremoved", emptySet()).orEmpty().toMutableSet()
    val failures = mutableSetOf<String>()
    for (record in dao.downloads()) {
        val old = record.artworkUri?.takeIf { it.startsWith("content://") } ?: continue
        try {
            val uri = old.toUri()
            val info = context.legacyCover(record, uri)
            val aliases = downloadUriAliases(context, record.uri).toList()
            withContext(NonCancellable) {
                store.migrate(record, info.name, info.size, open = {
                    checkNotNull(context.contentResolver.openInputStream(uri))
                }, commit = { file ->
                    val art = Uri.fromFile(file).toString()
                    db.withTransaction {
                        check(dao.download(record.uri) == record)
                        dao.putDownload(record.copy(artworkUri = art))
                        dao.setDownloadArt(aliases, art)
                        dao.replaceHistoryArt(old, art)
                        dao.artworkReferences(old) == 0
                    }
                }, delete = {
                    pending.add(old)
                    prefs.edit { putStringSet("unremoved", pending.toSet()) }
                    check(context.legacyCover(record, uri) == info)
                    val deleted = if (info.document) DocumentsContract.deleteDocument(context.contentResolver, uri)
                        else context.contentResolver.delete(uri, null, null) == 1
                    if (deleted) {
                        pending.remove(old)
                        prefs.edit { putStringSet("unremoved", pending.toSet()) }
                        if (info.document) runCatching { context.rescanDeletedDocument(uri) }
                    }
                    deleted
                })
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failures.add(old)
        }
    }
    return pending + failures
}

internal suspend fun deleteDownload(context: Context, audio: String) = withContext(NonCancellable) {
    val db = LibraryDatabase.get(context)
    val uri = audio.toUri()
    val aliases = downloadUriAliases(context, audio).toList()
    val removed = if (DocumentsContract.isDocumentUri(context, uri))
        DocumentsContract.deleteDocument(context.contentResolver, uri)
    else context.contentResolver.delete(uri, null, null) > 0
    check(removed) { "Cannot delete this file. Check folder access." }
    val art = db.withTransaction {
        val current = db.cache().download(audio)?.artworkUri
        db.cache().removeDownload(audio)
        db.library().remove(db.cache().indexedIds(aliases))
        current?.takeIf { it.startsWith("file://") && db.cache().artworkReferences(it) == 0 }
    }
    if (art != null) {
        val file = File(checkNotNull(art.toUri().path))
        check(DownloadArtwork(context.filesDir).remove(audio, file)) { "Could not remove download artwork: $art" }
    }
}
