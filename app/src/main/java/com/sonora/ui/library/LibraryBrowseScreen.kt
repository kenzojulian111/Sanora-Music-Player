package com.sonora.ui.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.player.LibraryState
import com.sonora.ui.*

@Composable
fun LibraryBrowseScreen(
    destination: String, selection: String?, library: LibraryState, currentId: String?, query: String,
    onQuery: (String) -> Unit, searchResults: List<Track>, onBack: () -> Unit, onOpen: (String, String?) -> Unit,
    onPlay: (List<Track>, String) -> Unit, onPlayGroup: (List<Track>, Boolean) -> Unit,
    onRefresh: () -> Unit, onAddFolder: () -> Unit, onRemoveFolder: (String) -> Unit,
    onCreate: () -> Unit, onPin: (String) -> Unit, hasPermission: Boolean,
    onPermission: () -> Unit, onSettings: () -> Unit, showBack: Boolean = true,
) {
    val title = when (destination) {
        "tracks" -> "All tracks"; "albums" -> "Albums"; "artists" -> "Artists"
        "folders" -> "Local folders"; "cue" -> "CUE albums"; "liked" -> "Liked Music"
        "playlists" -> "Playlists"; "search" -> "Search"
        "album", "cueAlbum" -> library.tracks.find { albumKey(it) == selection }?.album ?: "Album"
        "playlist" -> library.playlists.find { it.id == selection }?.name ?: "Playlist"
        "folder" -> library.folders.find { it.uri == selection }?.name ?: selection.orEmpty()
        else -> selection.orEmpty()
    }
    val displayed = remember(destination, selection, query, searchResults, library.tracks, library.favorites, library.playlistTracks) {
        val tracks = when (destination) {
            "liked" -> library.tracks.filter { it.id in library.favorites }
            "playlist" -> {
                val byId = library.tracks.associateBy { it.id }
                library.playlistTracks.filter { it.playlistId == selection }.sortedBy { it.position }.mapNotNull { byId[it.trackId] }
            }
            "album", "cueAlbum" -> library.tracks.filter { albumKey(it) == selection && (destination != "cueAlbum" || it.endFrame != null) }.sortedWith(compareBy<Track> { it.trackNumber ?: Int.MAX_VALUE }.thenBy { it.title })
            "artist" -> library.tracks.filter { it.artist == selection }
            "folder" -> library.tracks.filter { it.folder == selection }
            "cue" -> library.tracks.filter { it.endFrame != null }
            else -> library.tracks
        }
        if (destination == "search") {
            searchResults
        } else tracks
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showBack) SymbolButton(Symbol.Back, "Back to Library", onBack) else Spacer(Modifier.width(48.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (destination == "playlists") SymbolButton(Symbol.Plus, "Create local playlist", onCreate)
            else if (destination == "playlist") {
                val pinned = library.playlists.find { it.id == selection }?.pinned == true
                SymbolButton(Symbol.Pin, if (pinned) "Unpin playlist" else "Pin playlist", { selection?.let(onPin) })
            } else SymbolButton(Symbol.Refresh, "Rescan local library", onRefresh)
        }
        if (destination == "search") OutlinedTextField(
            query, onQuery, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            placeholder = { Text("Tracks, albums, artists") }, singleLine = true,
            leadingIcon = { Glyph(Symbol.Search) }, shape = RoundedCornerShape(22.dp),
            trailingIcon = { if (query.isNotEmpty()) SymbolButton(Symbol.Close, "Clear search", { onQuery("") }) },
        )
        if (destination in listOf("tracks", "liked", "album", "cueAlbum", "artist", "folder", "playlist")) {
            Text("${displayed.size} tracks · On your device", Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ onPlayGroup(displayed, false) }, enabled = displayed.isNotEmpty(), shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) { Glyph(Symbol.Play, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Play all") }
                OutlinedButton({ onPlayGroup(displayed, true) }, enabled = displayed.isNotEmpty(), shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) { Glyph(Symbol.Shuffle, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Shuffle") }
            }
        }
        when (destination) {
            "albums", "cue" -> {
                val groups = remember(displayed) { displayed.groupBy(::albumKey).toSortedMap() }
                if (groups.isEmpty()) EmptyCollection(if (destination == "cue") "No CUE albums yet" else "Your albums live here", "Add a music folder to discover embedded artwork, metadata, and CUE sheets.", onAddFolder)
                else LazyVerticalGrid(GridCells.Adaptive(144.dp), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 148.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    gridItems(groups.entries.toList(), key = { it.key }) { (key, tracks) ->
                        Column(Modifier.clickable { onOpen(if (destination == "cue") "cueAlbum" else "album", key) }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CoverArt(tracks.first(), Modifier.fillMaxWidth().aspectRatio(1f), cornerRadius = 20.dp)
                            Text(tracks.first().album, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(tracks.first().albumArtist.ifBlank { tracks.first().artist }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            "artists" -> LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 148.dp)) {
                val groups = library.tracks.groupBy { it.artist }.toSortedMap()
                if (groups.isEmpty()) item { EmptyCollection("Meet your artists", "Scan local music to browse by artist.", onAddFolder) }
                items(groups.entries.toList(), key = { it.key }) { (artist, tracks) -> CollectionRow(artist, "${tracks.size} tracks", tracks.first(), Symbol.Person) { onOpen("artist", artist) } }
            }
            "folders" -> LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 148.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    Text("Music stays on your device. Folder access is remembered for future scans.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    Button(onAddFolder, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) { Glyph(Symbol.Plus, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Add Music Folder") }
                    if (library.loading) Text(library.scanMessage.ifBlank { "Scanning local music…" }, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
                }
                if (!hasPermission) item { PermissionCard(onPermission, onSettings) }
                val deviceTracks = library.tracks.filter { it.folder == "Device audio" }
                if (hasPermission || deviceTracks.isNotEmpty()) item { CollectionRow("Device audio", "${deviceTracks.size} tracks · MediaStore", deviceTracks.firstOrNull(), Symbol.Library) { onOpen("folder", "Device audio") } }
                items(library.folders, key = { it.uri }) { folder ->
                    GlassSurface { Column(Modifier.padding(14.dp)) {
                        CollectionRow(folder.name, "${library.tracks.count { it.folder == folder.uri }} tracks · SAF", null, Symbol.Folder) { onOpen("folder", folder.uri) }
                        Text("Folder access saved", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton({ onRemoveFolder(folder.uri) }) { Text("Remove from library") }
                    } }
                }
            }
            "playlists" -> LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 148.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                item { PlaylistCard("Liked Music", library.tracks.filter { it.id in library.favorites }, { onOpen("liked", null) }, liked = true) }
                gridItems(library.playlists, key = { it.id }) { playlist ->
                    val byId = library.tracks.associateBy { it.id }
                    val tracks = library.playlistTracks.filter { it.playlistId == playlist.id }.mapNotNull { byId[it.trackId] }
                    PlaylistCard(playlist.name, tracks, { onOpen("playlist", playlist.id) }, pinned = playlist.pinned)
                }
            }
            else -> if (displayed.isEmpty()) {
                if (destination == "search") EmptyCollection(if (query.isBlank()) "Find your next listen" else "No local matches", if (query.isBlank()) "Search the music in your local library." else "Try another title, artist, or album.")
                else EmptyCollection(if (destination == "liked") "Keep your favorites close" else "Nothing here yet", if (destination == "liked") "Tap the star in Now Playing to save a track." else "Add music from your device or choose tracks for this playlist.", if (destination in listOf("tracks", "folder")) onAddFolder else null)
            } else LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 148.dp)) {
                items(displayed, key = { it.id }) { track -> LocalTrackRow(track, track.id == currentId) { onPlay(displayed, track.id) } }
            }
        }
    }
}

@Composable
fun LocalTrackRow(track: Track, active: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CoverArt(track, Modifier.size(52.dp), cornerRadius = 12.dp, pixels=128)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
            Text("${track.artist} · ${track.formatLabel()}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(time(track.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CollectionRow(title: String, subtitle: String, track: Track?, symbol: Symbol, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (track != null) CoverArt(track, Modifier.size(54.dp)) else GlassSurface(Modifier.size(54.dp)) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Glyph(symbol) } }
        Column(Modifier.weight(1f)) { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Glyph(Symbol.Chevron, Modifier.size(16.dp))
    }
}

@Composable
fun PermissionCard(onPermission: () -> Unit, onSettings: () -> Unit) {
    GlassSurface { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Discover device audio", style = MaterialTheme.typography.titleMedium)
        Text("Allow audio access to scan device music, or add a folder using the picker.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row { TextButton(onPermission) { Text("Allow audio access") }; TextButton(onSettings) { Text("Settings") } }
    } }
}

@Composable
private fun EmptyCollection(title: String, detail: String, action: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(32.dp)); Glyph(Symbol.Library, Modifier.size(40.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) OutlinedButton(action) { Text("Add Music Folder") }
    }
}
