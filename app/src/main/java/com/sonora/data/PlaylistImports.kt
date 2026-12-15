package com.sonora.data

import android.content.Context
import com.sonora.qobuz.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal class PlaylistImports(context: Context) {
    private val app = context.applicationContext
    private val db = LibraryDatabase.get(app)
    private val dao = db.imports()
    private suspend fun library() = db.library().observeTracks().first().map { it.track() }
    private val resolver = WaterfallTrackResolver(qobuz = { query, exact ->
        val client = QobuzApiClient.get(app)
        if (client.account.state.value == QobuzAuthState.ACTIVE) client.search(query, exact) else emptyList()
    })

    suspend fun importPlaylist(url: String, enrich: Boolean, progress: (String) -> Unit): String {
        val (playlist, rows) = withContext(Dispatchers.IO) { SpotifyPublicPlaylistParser.fetch(url) }
        dao.replace(playlist, rows)
        val snapshot = library()
        for (row in dao.observeTracks(playlist.playlistId).first()) {
            currentCoroutineContext().ensureActive()
            progress("Matching " + (row.positionIndex + 1) + " / " + rows.size)
            withContext(Dispatchers.IO) {
                val code = if (!enrich || row.isrc != null) row.isrc else try {
                    SpotifyPublicPlaylistParser.lookupIsrc(row)
                } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                dao.update(resolver.resolve(row.copy(isrc = code), snapshot))
            }
        }
        return playlist.playlistId
    }

    suspend fun resolve(row: ImportedPlaylistTrackEntity): Track? = withContext(Dispatchers.IO) {
        val tracks = library()
        val result = resolver.resolve(row, tracks)
        dao.update(result)
        val target = result.resolvedTargetId ?: return@withContext null
        when (result.resolvedOrigin) {
            "LOCAL_FLAC" -> tracks.find { it.id == target }
            "QOBUZ_FLAC" -> target.removePrefix("qobuz:").toLongOrNull()?.let { id ->
                Track("qobuz:$id", "qobuz://track/$id", row.title, row.artist, row.album.orEmpty(),
                    row.durationMs, "audio/flac", row.artworkUrl)
            }
            else -> null
        }
    }
}
