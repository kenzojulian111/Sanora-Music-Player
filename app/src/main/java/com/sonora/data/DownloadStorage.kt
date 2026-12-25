package com.sonora.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.UUID

class DownloadStorage(private val context: Context) {
    private val prefs = context.getSharedPreferences("sonora_downloads", Context.MODE_PRIVATE)
    val tree: String? get() = prefs.getString("tree_uri", null)?.takeIf { it.isNotBlank() }
    val changes get() = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "tree_uri") trySend(tree)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(tree)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun useInternal() { prefs.edit().remove("tree_uri").apply() }

    /** Retain old grants so existing downloads survive destination switches. */
    fun select(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val folder = DocumentFile.fromTreeUri(context, uri)
            ?: error("This folder is unavailable. Choose another folder.")
        check(folder.isDirectory && folder.canWrite()) { "This folder is read-only. Choose a writable folder." }
        val probe = folder.createFile("application/octet-stream", ".sonora-write-test-" + UUID.randomUUID())
            ?: error("Cannot create files in this folder.")
        try {
            context.contentResolver.openOutputStream(probe.uri, "w")?.use { it.write(0) }
                ?: error("Cannot write to this folder.")
        } finally { probe.delete() }
        prefs.edit().putString("tree_uri", uri.toString()).apply()
    }

    fun label(tree: String?): String {
        if (tree == null) return "Internal storage / " + RELATIVE_PATH.trimEnd('/')
        return runCatching {
            val uri = Uri.parse(tree)
            val id = DocumentsContract.getTreeDocumentId(uri)
            if (uri.authority != "com.android.externalstorage.documents")
                return "Custom folder / " + (DocumentFile.fromTreeUri(context, uri)?.name ?: id.substringAfter(':'))
            val volume = id.substringBefore(':')
            val root = if (volume == "primary") "Internal storage" else "SD Card ($volume)"
            root + id.substringAfter(':', "").split('/').filter { it.isNotBlank() }.joinToString(" / ", prefix = " / ")
        }.getOrElse { "Custom folder / " + runCatching { DocumentFile.fromTreeUri(context, Uri.parse(tree))?.name }.getOrNull().orEmpty().ifBlank { "Selected folder" } }
    }

    fun freeBytes(tree: String?): Long? = runCatching {
        val directory = if (tree == null) Environment.getExternalStorageDirectory() else {
            val uri = Uri.parse(tree)
            // Only Android's external-storage provider identifies a volume in
            // the tree ID. Never report phone storage for a cloud provider.
            if (uri.authority != "com.android.externalstorage.documents") return null
            val id = DocumentsContract.getTreeDocumentId(uri).substringBefore(':')
            if (id == "primary") Environment.getExternalStorageDirectory()
            else if (Build.VERSION.SDK_INT >= 30) {
                context.getSystemService(StorageManager::class.java)?.storageVolumes
                    ?.firstOrNull { it.uuid.equals(id, ignoreCase = true) }?.directory ?: return null
            } else return null
        }
        StatFs(directory.absolutePath).availableBytes
    }.getOrNull()

    fun overlaps(tree: String, local: List<ScannedFolderEntity>): Boolean = runCatching {
        val picked = DocumentsContract.getTreeDocumentId(Uri.parse(tree)).trimEnd('/')
        local.any {
            runCatching {
                val id = DocumentsContract.getTreeDocumentId(Uri.parse(it.uri)).trimEnd('/')
                id == picked || id.startsWith(picked + "/") || (picked.endsWith(':') && id.startsWith(picked))
            }.getOrDefault(false)
        }
    }.getOrDefault(false)

    companion object { const val RELATIVE_PATH = "Music/SONORA/Downloads/" }
}

/** A SAF download can also appear in a later MediaStore scan. Keep one playable library row. */
internal fun downloadUriAliases(context: Context, uri: String): Set<String> = buildSet {
    add(uri)
    if (android.os.Build.VERSION.SDK_INT < 29) return@buildSet
    val parsed = Uri.parse(uri)
    val media = if (parsed.authority == "media") parsed else runCatching {
        android.provider.MediaStore.getMediaUri(context, parsed)
    }.getOrNull() ?: return@buildSet
    add(media.toString())
    if (media.pathSegments.firstOrNull() == "external_primary") {
        add(media.toString().replace("/external_primary/", "/external/"))
    }
}
