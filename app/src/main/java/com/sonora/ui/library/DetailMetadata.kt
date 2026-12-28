package com.sonora.ui.library

import com.sonora.data.Track
import com.sonora.data.YtmPlaylistCache
import com.sonora.data.history.durationLabel
import com.sonora.player.YtmBrowseUiState
import com.sonora.ui.formatLabel

private fun trackCountLabel(count: Int) = if (count == 1) "1 track" else "$count tracks"

private val countSegment = Regex("""[0-9][0-9,. ]*[KMB]?\s*(tracks?|songs?|lagu)""", RegexOption.IGNORE_CASE)
private fun String.sourceName() = when (val name = trim().lowercase()) {
    "ytm", "yt music", "youtubemusic" -> "youtube music"
    else -> name
}

/** The shelf subtitle can repeat the title, provider or a stale track count. */
internal fun playlistHeaderLines(
    subtitle: String?, sourceLabel: String, trackCount: Int?, title: String = "",
): List<String> {
    val source = sourceLabel.sourceName()
    val heading = title.sourceName()
    val labels = setOf(source, heading, "playlist", "")
    val owner = subtitle.orEmpty().split('•', '·').map { it.trim() }
        .takeWhile { !countSegment.matches(it) }
        .firstOrNull { it.sourceName() !in labels }
    val info = listOfNotNull(sourceLabel.takeUnless { source == heading }, trackCount?.let(::trackCountLabel))
    return listOfNotNull(owner, info.joinToString(" · ").takeIf { it.isNotEmpty() })
}

internal fun ytmHeaderLines(title: String, state: YtmBrowseUiState, metadata: YtmPlaylistCache?): List<String> {
    // A missing response is not evidence of an empty playlist. A successful empty response is.
    val awaitingSongs = state.songs.isEmpty() && (state.loading || state.error != null)
    val count = if (awaitingSongs) metadata?.trackCount else state.songs.size
    return playlistHeaderLines(metadata?.subtitle, "YouTube Music", count, title)
}

internal fun collectionHeaderLines(
    title: String, tracks: List<Track>, isPlaylist: Boolean, origin: String? = null, cue: Boolean = false,
): List<String> = buildList {
    val first = tracks.firstOrNull()
    val credit = if (isPlaylist) origin else first?.run { albumArtist.ifBlank { artist } }
    credit?.trim()?.takeIf { it.isNotEmpty() && !it.equals(title.trim(), true) }?.let { add(it) }
    add("${trackCountLabel(tracks.size)} · ${durationLabel(tracks.sumOf { it.durationMs })}")
    if (!isPlaylist && first != null) {
        val format = first.formatLabel()
        val label = if (tracks.any { it.formatLabel() != format }) "Mixed formats" else format
        add(if (cue) "CUE Album · $label" else label)
    }
}
