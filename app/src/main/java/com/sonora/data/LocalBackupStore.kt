package com.sonora.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.room.withTransaction
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** All entry points run on IO. Never ask SAF to reopen a document after the user approves it. */
internal class LocalBackupStore(
    private val context: Context,
    private val db: LibraryDatabase = LibraryDatabase.get(context),
) {
    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    suspend fun export(uri: Uri) {
        val settings = BackupPreferences.files.associateWith { name ->
            prefs(name).all.filterKeys { BackupPreferences.included(name, it) }.mapValues { requireNotNull(it.value) }
        }
        val store = LyricsOverrideStore(context)
        val lyrics = store.overrideTrackIds().map { id ->
            val meta = store.meta(id)
            SavedLyrics(id, meta.sourceId, store.readManualLyrics(id), meta.offsetMs)
        }
        val snapshot = db.withTransaction {
            val dao = db.library()
            LocalBackup(System.currentTimeMillis(), dao.allHistory(), dao.allPlaylists(), dao.allPlaylistTracks(),
                dao.allFavorites(), db.history().allEvents(), settings, lyrics)
        }
        val text = snapshot.encode()
        val bytes = text.toByteArray()
        require(bytes.size <= MAX_BACKUP_BYTES)
        decodeBackup(text) // Never produce a document that this build would reject.
        checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
    }

    fun preview(uri: Uri): LocalBackup {
        val output = ByteArrayOutputStream()
        checkNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = stream.read(chunk)
                if (n <= 0) break
                require(output.size() + n <= MAX_BACKUP_BYTES)
                output.write(chunk, 0, n)
            }
        }
        val text = output.toByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
        return decodeBackup(text)
    }

    private suspend fun writeLibrary(snapshot: LocalBackup) {
        val dao = db.library()
        val history = db.history()
        if (!snapshot.legacy) {
            dao.clearPlaylistTracks()
            dao.clearPlaylists()
            dao.clearFavorites()
            dao.clearHistory()
            history.clearEvents()
        }
        // Legacy files omit the title/artist/album/genre snapshots: never replace richer local rows.
        val keepEvents = if (snapshot.legacy) history.allEvents().mapTo(HashSet()) { it.eventId } else emptySet()
        val keepHistory = if (snapshot.legacy) dao.allHistory().mapTo(HashSet()) { it.trackId } else emptySet()
        val keepLists = if (snapshot.legacy) dao.allPlaylists().mapTo(HashSet()) { it.id } else emptySet()
        dao.putHistory(snapshot.history.filterNot { it.trackId in keepHistory })
        snapshot.playlists.filterNot { it.id in keepLists }.forEach { dao.putPlaylist(it) }
        dao.putPlaylistTracks(snapshot.playlistTracks.filterNot { it.playlistId in keepLists })
        dao.addFavorites(snapshot.favorites.map(::FavoriteEntity))
        history.putAll(snapshot.events.filterNot { it.eventId in keepEvents })
    }

    suspend fun restore(snapshot: LocalBackup) {
        if (snapshot.legacy) {
            db.withTransaction { writeLibrary(snapshot) }
            return
        }
        val stage = Files.createTempDirectory(context.filesDir.toPath(), "lyrics-import-").toFile()
        val next = stage.resolve("next")
        val previous = stage.resolve("previous")
        val live = context.filesDir.resolve("lyrics_overrides")
        val stagingPrefs = prefs("lyrics_restore_staging")
        val meta = prefs("lyrics_cache_meta")
        val oldMeta = meta.all
        val settings = BackupPreferenceTransaction(::prefs)
        var installed = false
        var metadataAttempted = false
        try {
            check(next.mkdir())
            check(stagingPrefs.edit().clear().commit())
            val staged = LyricsOverrideStore(stagingPrefs) { next }
            for (row in snapshot.lyrics) {
                when (row.sourceId) {
                    null -> Unit
                    "none" -> staged.setNone(row.trackId)
                    else -> staged.saveManualLyrics(row.trackId, checkNotNull(row.raw), row.sourceId)
                }
                staged.setOffsetMs(row.trackId, row.offsetMs)
            }
            val touchedIds = LyricsOverrideStore(context).overrideTrackIds() + staged.overrideTrackIds()
            val newMeta = stagingPrefs.all
            val prefixes = (oldMeta.keys + newMeta.keys).filter { it.endsWith("_track") }.mapTo(HashSet()) { it.substringBefore('_') }
            val mergedMeta = oldMeta.filterKeys { it.substringBefore('_') !in prefixes } + newMeta
            // Keep the original side files until Room commits. Rollback is also needed for preference IO failures.
            withContext(NonCancellable) {
                try {
                    db.withTransaction {
                        writeLibrary(snapshot)
                        touchedIds.forEach { db.library().invalidateLyrics(it) }
                        if (live.exists()) move(live, previous)
                        move(next, live)
                        installed = true
                        metadataAttempted = true
                        meta.replaceBackupValues(oldMeta.keys, mergedMeta)
                        settings.install(snapshot.preferences)
                    }
                } catch (failure: Exception) {
                    fun rollback(action: () -> Unit) {
                        try { action() } catch (rollbackFailure: Exception) { failure.addSuppressed(rollbackFailure) }
                    }
                    if (installed) rollback { move(live, next) }
                    if (previous.exists()) rollback { move(previous, live) }
                    if (metadataAttempted) rollback { meta.replaceBackupValues(mergedMeta.keys, oldMeta) }
                    rollback { settings.rollback() }
                    throw failure
                }
            }
            previous.deleteRecursively()
        } finally {
            stagingPrefs.edit().clear().apply()
            // If rollback itself failed, preserve the original directory for recovery.
            if (!previous.exists()) stage.deleteRecursively()
        }
    }

    private fun move(from: File, to: File) { Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE) }
}

/** Snapshot only active settings; a failed commit may already have changed the in-memory store. */
internal class BackupPreferenceTransaction(preferences: (String) -> SharedPreferences) {
    private val stores = BackupPreferences.files.associateWith(preferences)
    private val previous = stores.mapValues { (name, prefs) ->
        prefs.all.filterKeys { BackupPreferences.included(name, it) }
    }
    private val attempted = LinkedHashSet<String>()

    fun install(settings: Map<String, Map<String, Any>>) {
        require(settings.keys == BackupPreferences.files)
        settings.forEach { (name, values) -> require(values.keys.all { BackupPreferences.included(name, it) }) }
        BackupPreferences.files.forEach { name ->
            val prefs = stores.getValue(name)
            attempted.add(name)
            prefs.replaceBackupValues(prefs.all.keys.filterTo(HashSet()) { BackupPreferences.included(name, it) },
                settings.getValue(name))
        }
    }

    fun rollback() {
        var failure: Exception? = null
        attempted.toList().asReversed().forEach { name ->
            try {
                val prefs = stores.getValue(name)
                prefs.replaceBackupValues(prefs.all.keys.filterTo(HashSet()) { BackupPreferences.included(name, it) },
                    previous.getValue(name))
            } catch (rollbackFailure: Exception) {
                if (failure == null) failure = rollbackFailure else failure!!.addSuppressed(rollbackFailure)
            }
        }
        failure?.let { throw it }
    }
}

private fun SharedPreferences.replaceBackupValues(keys: Set<String>, values: Map<String, *>) {
    val edit = edit()
    keys.forEach { edit.remove(it) }
    values.forEach { (key, value) ->
        when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Float -> edit.putFloat(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unsupported preference")
        }
    }
    check(edit.commit())
}
