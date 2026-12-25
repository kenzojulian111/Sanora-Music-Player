package com.sonora.data

import android.content.Context
import android.net.Uri
import com.sonora.addon.AddonStreamResolver
import com.sonora.qobuz.*
import com.sonora.ytm.YtmAuthStore
import com.sonora.ytm.YtmInnerTubeClient
import com.sonora.ytm.YtmParser
import com.sonora.ytm.YtmSong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal class PlaylistImports(context: Context) {
    private val app = context.applicationContext
    private val db = LibraryDatabase.get(app)
    private val dao = db.imports()
    private suspend fun library() = db.library().observeTracks().first().map { it.track() }
    private val ytmStore = YtmAuthStore(app)
    private val ytmClient = YtmInnerTubeClient(ytmStore)
    private val resolver = WaterfallTrackResolver(qobuz = { query, exact ->
        val client = QobuzApiClient.get(app)
        if (client.account.state.value == QobuzAuthState.ACTIVE) client.search(query, exact) else emptyList()
    }, addon = { query ->
        AddonStreamResolver.searchAll(app, query).map {
            WaterfallTrackResolver.YtmCandidate(it.toTrack(), it.formatHint)
        }
    }, ytm = { query ->
        // Signed-out is recorded as UNAUTH by the resolver's trace, exactly
        // like a Qobuz account that is not active.
        if (!ytmStore.isSignedIn) throw SecurityException("YouTube Music is not signed in")
        // Search every catalogue shelf, not just the mixed first page: the
        // ALL page alone often misses the actual song/video match.
        val byId = LinkedHashMap<String, WaterfallTrackResolver.YtmCandidate>()
        val all = YtmParser.songsDeep(ytmClient.search(query))
        all.forEach { byId.putIfAbsent(it.videoId, WaterfallTrackResolver.YtmCandidate(it.toTrack(), it.videoType)) }
        for (filter in listOf(com.sonora.ytm.YtmSearchFilter.SONG, com.sonora.ytm.YtmSearchFilter.VIDEO)) {
            try {
                YtmParser.songsDeep(ytmClient.search(query, filter)).forEach {
                    byId.putIfAbsent(it.videoId, WaterfallTrackResolver.YtmCandidate(it.toTrack(), it.videoType))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { /* the ALL results still count */ }
        }
        byId.values.toList()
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
            "YTM_OPUS", "YTM_OMV" -> target.removePrefix("ytm:").takeIf { it.isNotBlank() }?.let { videoId ->
                YtmSong(videoId, row.title, row.artist, row.album.orEmpty(), row.durationMs, row.artworkUrl,
                    isVideo = result.resolvedOrigin == "YTM_OMV").toTrack()
            }
            "ADDON" -> target.removePrefix("addon:").let { rest ->
                val configId = rest.substringBefore(":")
                val trackId = rest.substringAfter(":", "")
                if (configId.isBlank() || trackId.isBlank()) null
                else Track(target, "addon://$configId/${Uri.encode(trackId)}", row.title, row.artist,
                    row.album.orEmpty(), row.durationMs, null, row.artworkUrl)
            }
            else -> null
        }
    }
}
