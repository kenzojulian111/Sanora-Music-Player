package com.sonora.ui.library

import com.sonora.data.PlayHistoryEntity
import com.sonora.data.Track

data class ListeningRank(val name: String, val detail: String, val plays: Long, val track: Track, val listenedMs: Long)
data class ListeningInsights(
    val listenedMs: Long, val plays: Long, val song: ListeningRank?,
    val artist: ListeningRank?, val album: ListeningRank?,
)

/** Lifetime cards include history predating event analytics. */
fun listeningInsights(tracks: List<Track>, history: List<PlayHistoryEntity>): ListeningInsights {
    val byId = tracks.associateBy { it.id }
    val counted = history.filter { it.playCount > 0 && it.totalListenedMs > 0 }
    // Streamed plays are registered as local rows (folder "Streamed"), so byId
    // resolves them here; unregistered ids have no snapshot on this entity.
    val known = counted.mapNotNull { h -> byId[h.trackId]?.let { h to it } }
    fun rank(key: (Track) -> String, name: (Track) -> String, detail: (Track) -> String): ListeningRank? =
        known.filter { name(it.second).isNotBlank() }.groupBy { key(it.second) }.values.minWithOrNull(
            compareByDescending<List<Pair<PlayHistoryEntity, Track>>> { group -> group.sumOf { it.first.playCount } }
                .thenByDescending { group -> group.sumOf { it.first.totalListenedMs } }
                .thenBy { group -> name(group.first().second) },
        )?.let { group ->
            // Prefer a covered track for the artwork; fall back to the first
            // track (vinyl placeholder upstream only when nothing has cover).
            val t = group.firstOrNull { it.second.hasCover() }?.second ?: group.first().second
            ListeningRank(name(t), detail(t), group.sumOf { it.first.playCount }, t, group.sumOf { it.first.totalListenedMs })
        }
    return ListeningInsights(
        counted.sumOf { it.totalListenedMs }, counted.sumOf { it.playCount },
        rank({ it.id }, { it.title }, { it.artist }),
        rank({ it.artist.trim().lowercase() }, { it.artist.takeUnless { n -> n.equals("Unknown artist", true) }.orEmpty() }, { "" }),
        rank({ albumKey(it).lowercase() }, { it.album.takeUnless { n -> n.equals("Unknown album", true) }.orEmpty() }, { it.albumArtist.ifBlank { it.artist } }),
    )
}

fun albumKey(track: Track): String = "${track.album}\u0000${track.albumArtist.ifBlank { track.artist }}"

internal fun Track.hasCover() = pictureLength > 0 || !artworkUri.isNullOrBlank()

internal fun List<Track>.albumCover(): Track? = firstOrNull { it.hasCover() } ?: firstOrNull()
