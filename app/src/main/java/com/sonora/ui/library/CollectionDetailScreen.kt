package com.sonora.ui.library

import com.sonora.ui.glass.GlassDropdownMenu

import com.sonora.data.driveAlbum

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.player.LibraryState
import com.sonora.ui.*
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.glass.SonoraLiquidGlassSurface

@Composable
fun CollectionDetailScreen(
    destination: String,
    selection: String?,
    library: LibraryState,
    currentId: String?,
    onBack: () -> Unit,
    onPlay: (List<Track>, String) -> Unit,
    onPlayAll: (List<Track>, Boolean) -> Unit,
    onEnqueue: (String, Boolean) -> Unit,
    onInfo: (Track) -> Unit,
    onFavorite: (String) -> Unit,
    onAddToPlaylist: (String, String) -> Unit,
    onCreatePlaylist: () -> Unit,
) {
    val playlist = library.playlists.find { it.id == selection }
    val isPlaylist = destination == "playlist" || destination == "liked"
    val rawTracks = remember(destination, selection, library.tracks, library.favorites, library.playlistTracks) {
        when (destination) {
            "liked" -> library.tracks.filter { it.id in library.favorites }
            "playlist" -> {
                val byId = library.tracks.associateBy { it.id }
                library.playlistTracks.filter { it.playlistId == selection }.sortedBy { it.position }.mapNotNull { byId[it.trackId] }
            }
            else -> library.tracks.filter { albumKey(it) == selection && (destination != "cueAlbum" || it.endFrame != null) }
                .sortedWith(compareBy<Track> { it.discNumber ?: 0 }.thenBy { it.trackNumber ?: Int.MAX_VALUE }.thenBy { it.title })
        }
    }
    val title = when (destination) {
        "liked" -> "Liked Music"
        "playlist" -> playlist?.name ?: "Playlist"
        else -> rawTracks.firstOrNull()?.album ?: "Album"
    }
    val drive = remember(rawTracks, isPlaylist) { !isPlaylist && rawTracks.driveAlbum() }
    val driveLabel = if (drive) stringResource(R.string.drive_provider) else null
    val lines = remember(title, destination, rawTracks, playlist?.origin, driveLabel) {
        val metadata = collectionHeaderLines(title, rawTracks, isPlaylist, playlist?.origin, cue = destination == "cueAlbum")
        if (driveLabel != null) metadata + driveLabel else metadata
    }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var selectedSort by remember { mutableStateOf("Track order") }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var trackMenu by remember { mutableStateOf<Track?>(null) }
    val filtered = remember(rawTracks, query, selectedSort) {
        val matching = rawTracks.filter { query.isBlank() || it.title.contains(query, true) || it.artist.contains(query, true) }
        when (selectedSort) {
            "Title A–Z" -> matching.sortedBy { it.title.lowercase() }
            "Duration" -> matching.sortedByDescending { it.durationMs }
            "Artist" -> matching.sortedBy { it.artist.lowercase() }
            else -> matching
        }
    }
    val bitmap = rememberDetailCover(playlist?.coverUrl, rawTracks, isPlaylist)
    var adding by remember(selection) { mutableStateOf(false) }
    val liked = rawTracks.isNotEmpty() && rawTracks.all { it.id in library.favorites }

    fun toggleFavorites() {
        rawTracks.filter { liked || it.id !in library.favorites }.forEach { onFavorite(it.id) }
    }
    if (adding && playlist != null) {
        val available = remember(library.tracks, rawTracks) {
            val existing = rawTracks.mapTo(hashSetOf()) { it.id }
            library.tracks.filterNot { it.id in existing }
        }
        val sheet = remember { PlaylistSheetState() }
        PlaylistSheet("Add to $title", sheet, { adding = false }) {
            if (available.isEmpty()) Text(stringResource(R.string.no_tracks))
            else LazyColumn(Modifier.weight(1f, fill = false)) {
                items(available, key = { it.id }) { track ->
                    ListItem(headlineContent = { Text(track.title) }, supportingContent = { Text(track.artist) },
                        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        modifier = Modifier.clickable(enabled = !sheet.closing) {
                            sheet.close { onAddToPlaylist(playlist.id, track.id) }
                        })
                }
            }
            TextButton({ sheet.close() }, Modifier.align(Alignment.End)) { Text("Close") }
        }
    }
    val favoriteLabel = if (liked) "Remove collection from favorites" else "Add collection to favorites"
    if (moreMenu) PlaylistOptions(title, { moreMenu = false }) {
        Option("Play all", Symbol.Play, enabled = filtered.isNotEmpty()) { onPlayAll(filtered, false) }
        Option("Shuffle collection", Symbol.Shuffle, enabled = filtered.isNotEmpty()) { onPlayAll(filtered, true) }
        if (playlist != null) Option(favoriteLabel, Symbol.Star, enabled = rawTracks.isNotEmpty(), action = ::toggleFavorites)
        Option("Create playlist", Symbol.Plus, action = onCreatePlaylist)
    }
    trackMenu?.let { track ->
        PlaylistOptions(track.title, { trackMenu = null }) {
            Option("Play Next", Symbol.Next) { onEnqueue(track.id, true) }
            Option("Add to Queue", Symbol.Queue) { onEnqueue(track.id, false) }
            Option("View Signal Info", Symbol.Info) { onInfo(track) }
        }
    }
    val rows = com.sonora.ui.theme.rememberDetailEntrance(rawTracks.isNotEmpty()).rows
    DetailScreen(title, bitmap, lines, filtered.isNotEmpty(), onBack, { onPlayAll(filtered, false) }, { onPlayAll(filtered, true) },
        albumId = selection.takeUnless { isPlaylist },
        badge = {
            if (!isPlaylist) {
                if (drive) DriveBadge(Modifier.align(Alignment.TopStart).padding(8.dp))
                AlbumHiResMark(rawTracks, Modifier.align(Alignment.TopEnd).padding(12.dp))
            }
        },
        extraAction = {
            SonoraLiquidGlassSurface(tier = LiquidGlassTier.CHROME) {
                when {
                    playlist != null -> SymbolButton(Symbol.Plus, "Add song", { adding = true })
                    destination == "liked" -> SymbolButton(Symbol.Plus, "Create playlist", onCreatePlaylist)
                    else -> SymbolButton(if (liked) Symbol.Star else Symbol.Plus, favoriteLabel, ::toggleFavorites, rawTracks.isNotEmpty())
                }
            }
        },
        toolbar = {
            SymbolButton(Symbol.Search, "Search in " + title, onClick = { searchOpen = !searchOpen; query = "" })
            Box {
                SymbolButton(Symbol.Sort, "Sort tracks", onClick = { sortMenu = true })
                GlassDropdownMenu(sortMenu, { sortMenu = false }) {
                    listOf("Track order", "Title A–Z", "Artist", "Duration").forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { selectedSort = option; sortMenu = false }) }
                }
            }
            SymbolButton(Symbol.More, "More collection options", onClick = { moreMenu = true })
        },
        status = {
            if (searchOpen) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                placeholder = { Text(stringResource(R.string.search_collection)) }, singleLine = true, shape = RoundedCornerShape(20.dp),
                trailingIcon = { SymbolButton(Symbol.Close, "Close search", { searchOpen = false; query = "" }) })
        },
    ) {
        if (filtered.isEmpty()) item { Text(if (query.isBlank()) stringResource(R.string.collection_empty) else stringResource(R.string.no_tracks), Modifier.padding(horizontal = 24.dp, vertical = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(filtered, key = { _, track -> track.id }) { index, track ->
            DetailTrackRow(rows.getOrNull(index) ?: Modifier, track, track.id == currentId, { onPlay(filtered, track.id) },
                artwork = { CoverArt(track, Modifier.fillMaxSize(), cornerRadius = 0.dp, pixels = 128) }) {
                SymbolButton(Symbol.More, "Options for " + track.title, onClick = { trackMenu = track })
            }
        }
    }
}
