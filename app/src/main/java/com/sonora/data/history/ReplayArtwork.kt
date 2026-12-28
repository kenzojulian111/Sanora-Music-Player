package com.sonora.data.history

import com.sonora.data.DownloadRecord
import com.sonora.data.Track
import com.sonora.ui.coverKey
import com.sonora.ytm.YtmShelfItem
import java.io.File
import java.net.URI

private val videoKey = Regex("ytm:([A-Za-z0-9_-]{11})")

/** Transient artwork only. Queue entries never become indexed tracks or affect play eligibility. */
data class ReplayLiveArtwork(
    val queue: List<Track> = emptyList(),
    val artistPhotos: Map<String, String> = emptyMap(),
)

internal fun replayArtistPhotos(cards: List<YtmShelfItem>): Map<String, String> = cards
    .filter { it.videoId == null && it.browseId?.startsWith("UC") == true && it.title.isNotBlank() }
    .groupBy { it.title.trim().lowercase() }
    .mapNotNull { (name, matches) ->
        // Do not pick an arbitrary channel when two artists have the same name.
        if (matches.any { it.browseId != matches.first().browseId }) return@mapNotNull null
        matches.firstNotNullOfOrNull { it.artworkUrl.coverUri() }?.let { name to it }
    }.toMap()

internal inline fun <T : Any> ReplayRank.resolveCover(load: (Track) -> T?): T? =
    artworkCandidates.firstNotNullOfOrNull(load)

private fun String?.coverUri(): String? {
    val raw = this?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        raw.startsWith("https://") || raw.startsWith("http://") ->
            raw.takeIf { runCatching { URI(it).host != null }.getOrDefault(false) }
        raw.startsWith("content://") -> raw.takeIf { it.removePrefix("content://").substringBefore('/').isNotBlank() }
        raw.startsWith("file:/") -> raw.takeIf { it.removePrefix("file:").trim('/').isNotBlank() }
        raw.startsWith('/') -> "file://" + File(raw).toURI().rawPath
        else -> null
    }
}

private fun Track.coverSource(): Track? {
    val url = artworkUri.coverUri()
    val embedded = pictureOffset != null && pictureOffset >= 0 && pictureLength > 0 && uri.isNotBlank()
    if (url == null && !embedded) return null
    return if (url == artworkUri) this else copy(artworkUri = url)
}

/** Only a download record links a file to a stream. Titles and artists are not unique. */
internal class ReplayCoverSources(
    private val tracks: Map<String, Track>, downloads: List<DownloadRecord>,
    val urls: Map<String, List<String>>,
    private val live: ReplayLiveArtwork,
) {
    private val queueById = live.queue.groupBy { it.id }
    private val files = downloads.groupBy { it.trackId }
    private val streams = downloads.filter { it.videoId.isNotBlank() }.groupBy { "ytm:${it.videoId}" }

    fun artistImage(artist: String, ids: Set<String>): Track? {
        val url = live.artistPhotos[artist.trim().lowercase()].coverUri() ?: return null
        if (ids.none { videoKey.matches(it) || it in files }) return null
        // Use the same URI and cache key as a non-playable artist card on Home.
        return Track("", "", artist, "", "", 0, null, url)
    }

    fun queued(id: String) = queueById[id].orEmpty()

    fun related(id: String): List<Track> = buildList {
        for (record in streams[id].orEmpty()) {
            // Use the indexed file itself for the Library cache key and embedded picture.
            tracks[record.trackId]?.takeIf { it.uri == record.uri }?.let { add(it) }
            if (!record.artworkUri.isNullOrBlank()) add(record.track())
        }
        for (record in files[id].orEmpty()) {
            if (!record.artworkUri.isNullOrBlank()) add(record.track())
            val streamId = "ytm:${record.videoId}"
            if (!videoKey.matches(streamId)) continue
            val uri = "ytm://watch/${record.videoId}"
            add(tracks[streamId]?.takeIf { it.uri == uri }
                ?: Track(streamId, uri, record.title, record.artist, record.album, 0, null, null))
        }
    }
}

/** Keep image choices separate from playback tracks and ranking tie breakers. */
internal class ReplayArtwork {
    private class Song(val track: Track) {
        var plays = 0
        var ms = 0L
        val snapshots = linkedSetOf<String>()
    }
    private val songs = linkedMapOf<String, Song>()

    fun add(track: Track, event: PlaybackHistoryEntity) {
        val song = songs.getOrPut(track.id) { Song(track) }
        song.plays++
        song.ms += event.listenedDurationMs
        event.artworkUri?.takeIf { it.isNotBlank() }?.let { song.snapshots.add(it) }
    }

    fun candidates(sources: ReplayCoverSources, artist: String? = null): List<Track> {
        val covers = mutableListOf<Track>()
        val thumbnails = mutableListOf<Track>()
        if (artist != null) sources.artistImage(artist, songs.keys)?.let(covers::add)
        for (song in songs.values.sortedWith(compareByDescending<Song> { it.plays }.thenByDescending { it.ms })) {
            fun collect(t: Track, snapshots: Set<String> = emptySet()) {
                val video = videoKey.matchEntire(t.id)?.groupValues?.get(1)
                val source = if (video != null && t.uri.isBlank()) t.copy(uri = "ytm://watch/$video") else t
                val local = source.coverSource()
                if (local != null) covers += local
                // A downloaded track can reuse a stream ID. Remote snapshots and cached
                // YTM artwork must use the stream's original URI, mtime and picture fields.
                fun cached(url: String) = if (video != null && url.startsWith("http"))
                    Track(t.id, "ytm://watch/$video", t.title, t.artist, t.album, 0, null, url)
                else source.copy(artworkUri = url, pictureOffset = null, pictureLength = 0)
                for (raw in snapshots) {
                    val url = raw.coverUri() ?: continue
                    if (url != local?.artworkUri || video != null) covers += cached(url)
                }
                // Preserve the exact key of the Mini Player, including its source URI and modified time.
                sources.queued(t.id).mapNotNullTo(covers) { it.coverSource() }
                for (raw in sources.urls[t.id].orEmpty()) raw.coverUri()?.let { covers += cached(it) }
                if (video != null) thumbnails += cached("https://i.ytimg.com/vi/$video/hqdefault.jpg")
            }
            collect(song.track, song.snapshots)
            for (related in sources.related(song.track.id)) collect(related)
        }
        return (covers + thumbnails).distinctBy { it.coverKey() }
    }
}
