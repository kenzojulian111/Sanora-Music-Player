package com.sonora.ui.library

import com.sonora.data.PlayHistoryEntity
import com.sonora.data.Track

data class ListeningRank(val name: String, val detail: String, val plays: Long, val track: Track)
data class ListeningInsights(
    val listenedMs: Long, val plays: Long, val song: ListeningRank?,
    val artist: ListeningRank?, val album: ListeningRank?,
)

/** Lifetime cards include history predating event analytics. */
fun listeningInsights(tracks: List<Track>, history: List<PlayHistoryEntity>): ListeningInsights {
    val byId = tracks.associateBy { it.id }
    val known = history.mapNotNull { h -> byId[h.trackId]?.let { h to it } }
    fun rank(key: (Track) -> String, name: (Track) -> String, detail: (Track) -> String): ListeningRank? =
        known.groupBy { key(it.second) }.values.sortedWith(
            compareByDescending<List<Pair<PlayHistoryEntity, Track>>> { group -> group.sumOf { it.first.playCount } }
                .thenByDescending { group -> group.sumOf { it.first.totalListenedMs } }
                .thenBy { group -> name(group.first().second) },
        ).firstOrNull()?.let { group ->
            val t = group.first().second
            ListeningRank(name(t), detail(t), group.sumOf { it.first.playCount }, t)
        }
    return ListeningInsights(
        history.sumOf { it.totalListenedMs }, history.sumOf { it.playCount },
        rank({ it.id }, { it.title }, { it.artist }),
        rank({ it.artist }, { it.artist }, { "Local artist" }),
        rank({ albumKey(it) }, { it.album }, { it.albumArtist.ifBlank { it.artist } }),
    )
}

fun albumKey(track: Track): String = "${track.album}\u0000${track.albumArtist.ifBlank { track.artist }}"

internal fun Track.hasCover() = pictureLength > 0 || !artworkUri.isNullOrBlank()

internal fun List<Track>.albumCover(): Track? = firstOrNull { it.hasCover() } ?: firstOrNull()
