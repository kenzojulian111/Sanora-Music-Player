package com.sonora.playback

import com.sonora.data.Track

data class PlaybackState(
    val connected: Boolean = false,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val currentId: String? = null,
    val title: String = "No track selected",
    val artist: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val queue: List<Track> = emptyList(),
    val album: String = "",
    val artworkUri: String? = null,
    val repeatMode: Int = 0,
    val shuffle: Boolean = false,
    val error: String? = null,
    val queueIndex: Int = -1,
    val entryKeys: List<String> = emptyList(),
) {
    val firstUpcoming: Int get() = 1 + (queueIndex.takeIf { it in queue.indices && queue[it].id == currentId }
        ?: queue.indexOfFirst { it.id == currentId })
}
