package com.sonora.data

import android.content.Context
import androidx.room.withTransaction
import com.sonora.ytm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.util.UUID

internal data class SpotifyTrackMatch(val metadata: ImportedPlaylistTrackEntity, val track: Track?, val local: Boolean, val unavailable: Boolean = false)

internal class ImportMatches(local: List<Track>) {
    private val index = PlaylistTrackMatcher.Index(local.map { it to false })
    private val resolved = mutableMapOf<Triple<String, String, Long>, SpotifyTrackMatch>()

    suspend fun resolve(row: ImportedPlaylistTrackEntity, search: suspend () -> Track?): SpotifyTrackMatch {
        val key = Triple(row.title, row.artist, row.durationMs)
        resolved[key]?.let { return it.copy(metadata = row) }
        val known = index.best(row.title, row.artist, row.durationMs)
        val result = SpotifyTrackMatch(row, known ?: search(), known != null)
        resolved[key] = result
        return result
    }
}

/** Nothing is persisted until the listener approves the editable checklist. */
internal class SpotifyPlaylistImport(context: Context) {
    private val app = context.applicationContext
    private val db = LibraryDatabase.get(app)
    private val client = YtmInnerTubeClient(YtmAuthStore(app))

    suspend fun match(rows: List<ImportedPlaylistTrackEntity>, progress: suspend (Int, SpotifyTrackMatch) -> Unit): List<SpotifyTrackMatch> = withContext(Dispatchers.Default) {
        val indexed = db.library().observeTracks().first().map { it.track() }
        val local = (indexed + downloadedTracks(indexed, db.cache().downloads())).distinctBy { it.id }.filter {
            it.uri.startsWith("content://") || it.uri.startsWith("file:") || it.uri.startsWith("/")
        }
        val matches = ImportMatches(local)
        var searched = false
        rows.mapIndexed { index, row ->
            currentCoroutineContext().ensureActive()
            val result = try {
                matches.resolve(row) {
                    if (searched) delay(120)
                    searched = true
                    val songs = YtmParser.songsDeep(client.search(row.title + " " + row.artist.substringBefore(','), YtmSearchFilter.SONG))
                    val candidates = songs.map { it.toTrack() to it.isAudioTrack }
                    PlaylistTrackMatcher.best(row.title, row.artist, row.durationMs, candidates)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                SpotifyTrackMatch(row, null, false, unavailable = true)
            }
            progress(index + 1, result)
            result
        }
    }

    suspend fun save(name: String, cover: String?, selected: List<SpotifyTrackMatch>): String {
        require(name.isNotBlank()) { "Enter a playlist name." }
        val tracks = selected.mapNotNull { it.track }.distinctBy { it.id }
        require(tracks.isNotEmpty()) { "Select at least one matched song." }
        val id = UUID.randomUUID().toString()
        db.withTransaction {
            val dao = db.library()
            // Preserve local metadata and downloaded files when a track is already indexed.
            for (track in tracks) {
                if (dao.trackById(track.id) == null) {
                    dao.put(listOf(TrackEntity.from(if (track.uri.startsWith("ytm://")) track.copy(folder = "Streamed") else track)))
                }
            }
            dao.putPlaylist(PlaylistEntity(id, name.trim(), coverUrl = cover, origin = "Imported from Spotify"))
            dao.putPlaylistTracks(tracks.mapIndexed { index, track -> PlaylistTrackEntity(id, track.id, index) })
        }
        return id
    }
}
