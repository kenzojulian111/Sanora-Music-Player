package com.sonora.ui.home

import com.sonora.data.Track
import com.sonora.ui.isHiRes
import com.sonora.player.LibraryState
import com.sonora.ui.library.albumKey
import com.sonora.ui.library.hasCover

data class LocalMood(val name: String, val tags: List<String>, val color: Long, val description: String)
val LocalMoods = listOf(
    LocalMood("Energy", listOf("energy", "rock", "j-rock", "jrock", "metal", "dance", "edm", "electronic", "pop", "anisong", "anime song", "punk"), 0xFF80672F, "Upbeat & energetic"),
    LocalMood("Relax", listOf("relax", "ambient", "classical", "acoustic", "instrumental", "piano", "ballad", "soundtrack", "new age"), 0xFF535B53, "Easy listening"),
    LocalMood("Chill", listOf("chill", "lo-fi", "lofi", "indie", "ambient", "jazz", "soul", "r&b"), 0xFF48535D, "A softer mix"),
    LocalMood("Late Night", listOf("late night", "night", "downtempo", "trip-hop", "dream pop", "ambient", "lo-fi", "jazz"), 0xFF4D4854, "For the quiet hours"),
)

fun moodTracks(library: LibraryState, mood: LocalMood): List<Track> {
    val playlists = library.playlists.filter { p -> mood.tags.any { p.name.contains(it, true) } }.map { it.id }.toSet()
    val playlistIds = library.playlistTracks.filter { it.playlistId in playlists }.map { it.trackId }.toSet()
    if (playlistIds.isNotEmpty()) return library.tracks.filter { it.id in playlistIds }
    val genreMatches = library.tracks.filter { track -> track.id in playlistIds || mood.tags.any { tag -> track.genre.contains(tag, true) } }
    if (genreMatches.isNotEmpty()) return genreMatches

    val byId = library.tracks.associateBy { it.id }
    val favorites = library.tracks.filter { it.id in library.favorites }
    val highRes = library.tracks.filter { it.isHiRes }
        .sortedWith(compareByDescending<Track> { it.sampleRate }.thenByDescending { it.bitDepth ?: 0 })
    val newlyAdded = library.tracks.sortedByDescending { it.addedAt }.take(12)
    val recent = library.history.sortedByDescending { it.lastPlayedAt }.mapNotNull { byId[it.trackId] }.distinctBy { it.id }
    return (genreMatches + favorites + highRes + newlyAdded + recent + library.tracks).distinctBy { it.id }.take(25)
}

fun recentTracks(library: LibraryState): List<Track> {
    val tracks = library.tracks.associateBy { it.id }
    return library.history.sortedByDescending { it.lastPlayedAt }.mapNotNull { tracks[it.trackId] }.distinctBy { it.id }.take(20)
}

fun mostPlayedTracks(library: LibraryState): List<Track> {
    val tracks = library.tracks.associateBy { it.id }
    return library.history.sortedWith(compareByDescending<com.sonora.data.PlayHistoryEntity> { it.playCount }.thenByDescending { it.totalListenedMs })
        .mapNotNull { tracks[it.trackId] }.distinctBy { it.id }.take(25)
}

private fun Track.hasAlbumName() = album.isNotBlank() && !album.equals("Unknown album", true)

internal fun recentRelease(tracks: List<Track>): Track? = tracks.maxWithOrNull(
    compareBy<Track> { it.hasAlbumName() }
        .thenBy { it.hasCover() }.thenBy { it.addedAt }
)

internal fun spotlight(tracks: List<Track>, release: Track?): Track? {
    val featured = release?.let(::albumKey)
    return tracks.asSequence().filter { it.isHiRes }
        .maxWithOrNull(compareBy<Track> { it.hasAlbumName() }.thenBy { it.hasCover() }.thenBy { albumKey(it) != featured }.thenBy { it.addedAt })
}
