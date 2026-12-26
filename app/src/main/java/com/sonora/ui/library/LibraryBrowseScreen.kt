package com.sonora.ui.library

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import com.sonora.player.YtmBrowseUiState
import com.sonora.ui.*

@Composable
fun LibraryBrowseScreen(
    destination: String, selection: String?, library: LibraryState, currentId: String?,
    onBack: () -> Unit, onOpen: (String, String?) -> Unit,
    onPlay: (List<Track>, String) -> Unit, onPlayGroup: (List<Track>, Boolean) -> Unit,
    onRefresh: () -> Unit, onAddFolder: () -> Unit, onRemoveFolder: (String) -> Unit,
    onCreate: () -> Unit, onPin: (String) -> Unit, onDelete: (String) -> Unit, hasPermission: Boolean,
    onPermission: () -> Unit, onSettings: () -> Unit, showBack: Boolean = true, playing: Boolean,
    ytmBrowseState: YtmBrowseUiState = YtmBrowseUiState(),
) {
    val title = when (destination) {
        "tracks" -> "All tracks"; "albums" -> "Albums"; "artists" -> "Artists"
        "folders" -> "Local folders"; "cue" -> "CUE albums"; "liked" -> "Liked Music"; "downloads" -> "Downloads"
        "playlists" -> "Playlists"
        "album", "cueAlbum" -> library.tracks.find { albumKey(it) == selection }?.album ?: "Album"
        "playlist" -> library.playlists.find { it.id == selection }?.name ?: "Playlist"
        "folder" -> library.folders.find { it.uri == selection }?.name ?: selection.orEmpty()
        "ytm" -> ytmBrowseState.title.ifBlank { "YouTube Music" }
        else -> selection.orEmpty()
    }
    val unfiltered = remember(destination, selection, library.tracks, library.favorites, library.playlistTracks, library.downloads, ytmBrowseState.songs) {
        when (destination) {
            "ytm" -> ytmBrowseState.songs.map { it.toTrack() }
            "liked" -> library.tracks.filter { it.id in library.favorites }
            "playlist" -> {
                val byId = library.tracks.associateBy { it.id }
                library.playlistTracks.filter { it.playlistId == selection }.sortedBy { it.position }.mapNotNull { byId[it.trackId] }
            }
            "album", "cueAlbum" -> library.tracks.filter { albumKey(it) == selection && (destination != "cueAlbum" || it.endFrame != null) }.sortedWith(compareBy<Track> { it.trackNumber ?: Int.MAX_VALUE }.thenBy { it.title })
            "artist" -> library.tracks.filter { it.artist == selection }
            "folder" -> library.tracks.filter { it.folder == selection }
            "cue" -> library.tracks.filter { it.endFrame != null }
            "downloads" -> com.sonora.data.downloadedTracks(library.tracks, library.downloads)
            // Streamed plays are registered in the library only so Recents,
            // Replay and search can count them; keep them out of the local
            // browse lists (tracks/albums/artists/cue share this branch).
            else -> library.tracks.filter { it.folder != "Streamed" }
        }
    }
    var smartHiRes by rememberSaveable { mutableStateOf(false) }
    var smartRecent by rememberSaveable { mutableStateOf(false) }
    var smartUnplayed by rememberSaveable { mutableStateOf(false) }
    var smartCue by rememberSaveable { mutableStateOf(false) }
    val playedIds = remember(library.history) { library.history.map { it.trackId }.toSet() }
    val displayed = remember(destination, unfiltered, smartHiRes, smartRecent, smartUnplayed, smartCue, playedIds) {
        if (destination != "tracks") return@remember unfiltered
        var r = unfiltered
        if (smartHiRes) r = r.filter { it.isHiRes }
        if (smartCue) r = r.filter { it.endFrame != null }
        if (smartUnplayed) r = r.filter { it.id !in playedIds }
        if (smartRecent) r = r.sortedByDescending { it.addedAt }
        r
    }
    var albumSort by rememberSaveable(destination) { mutableStateOf("A-Z") }
    var playlistMenu by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Pair<String, String>?>(null) }
    var deleteFromDetail by remember { mutableStateOf(false) }
    val groups = remember(destination, displayed, albumSort) {
        if (destination == "albums" || destination == "cue") {
            val grouped = displayed.groupBy(::albumKey).entries
            when (albumSort) {
                "Recently Added" -> grouped.sortedByDescending { e -> e.value.maxOfOrNull { it.addedAt } ?: 0L }
                "Year" -> grouped.sortedByDescending { e -> e.value.mapNotNull { it.year?.toIntOrNull() }.maxOrNull() ?: Int.MIN_VALUE }
                "Bit Depth" -> grouped.sortedByDescending { e -> e.value.maxOfOrNull { it.bitDepth ?: 0 } ?: 0 }
                else -> grouped.sortedBy { it.key.lowercase() }
            }
        }
        else emptyList()
    }
    val hiResAlbums = remember(groups) { groups.filter { album -> album.value.any { it.isHiRes } } }
    var hiResOnly by rememberSaveable(destination) { mutableStateOf(false) }
    val filtered = hiResOnly && hiResAlbums.isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showBack) SymbolButton(Symbol.Back, "Back", onBack) else Spacer(Modifier.width(12.dp))
            Text(title, Modifier.weight(1f), style = if (showBack) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (hiResAlbums.isNotEmpty()) FilterChip(
                selected = filtered, onClick = { hiResOnly = !filtered },
                label = { Text("Hi-Res · ${hiResAlbums.size}", maxLines = 1) },
                shape = RoundedCornerShape(50), border = null,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = .12f),
                    labelColor = MaterialTheme.colorScheme.primary, selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = Color.Black,
                ),
            )
            if (destination == "playlists") SymbolButton(Symbol.Plus, "Playlist actions", onCreate)
            else if (destination == "playlist") {
                val playlist = library.playlists.find { it.id == selection }
                val pinned = playlist?.pinned == true
                SymbolButton(Symbol.Pin, if (pinned) "Unpin playlist" else "Pin playlist", { selection?.let(onPin) })
                if (playlist != null && playlist.origin == null) {
                    Box {
                        SymbolButton(Symbol.More, "Playlist options", { playlistMenu = true })
                        DropdownMenu(playlistMenu, { playlistMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Delete playlist", color = MaterialTheme.colorScheme.error) },
                                onClick = { playlistMenu = false; deleteFromDetail = true; pendingDelete = playlist.id to playlist.name },
                            )
                        }
                    }
                }
            } else SymbolButton(Symbol.Refresh, "Rescan local library", onRefresh)
        }
        pendingDelete?.let { (id, name) ->
            DeletePlaylistDialog(name, { pendingDelete = null }) {
                onDelete(id)
                pendingDelete = null
                if (deleteFromDetail) onBack()
            }
        }
        if (destination == "ytm" && ytmBrowseState.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (destination == "ytm" && ytmBrowseState.error != null) Text(stringResource(R.string.ytm_refresh), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (destination == "tracks") {
            LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(smartHiRes, { smartHiRes = !smartHiRes }, label = { Text("24-bit Hi-Res", style = MaterialTheme.typography.labelMedium) }, shape = RoundedCornerShape(50))
                }
                item {
                    FilterChip(smartRecent, { smartRecent = !smartRecent }, label = { Text("Recently Added", style = MaterialTheme.typography.labelMedium) }, shape = RoundedCornerShape(50))
                }
                item {
                    FilterChip(smartUnplayed, { smartUnplayed = !smartUnplayed }, label = { Text("Unplayed", style = MaterialTheme.typography.labelMedium) }, shape = RoundedCornerShape(50))
                }
                item {
                    FilterChip(smartCue, { smartCue = !smartCue }, label = { Text("CUE", style = MaterialTheme.typography.labelMedium) }, shape = RoundedCornerShape(50))
                }
            }
        }
        if (destination in listOf("tracks", "liked", "album", "cueAlbum", "artist", "folder", "playlist", "ytm", "downloads")) {
            Text(
                if (destination == "ytm") "${displayed.size} tracks · YouTube Music" else "${displayed.size} tracks · On your device",
                Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ onPlayGroup(displayed, false) }, enabled = displayed.isNotEmpty(), shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) { Glyph(Symbol.Play, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Play all") }
                OutlinedButton({ onPlayGroup(displayed, true) }, enabled = displayed.isNotEmpty(), shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) { Glyph(Symbol.Shuffle, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Shuffle") }
            }
        }
        when (destination) {
            "albums", "cue" -> {
                if (groups.isEmpty()) EmptyCollection(if (destination == "cue") stringResource(R.string.no_cue) else stringResource(R.string.no_albums), stringResource(R.string.album_help), onAddFolder)
                else {
                    val shown = if (filtered) hiResAlbums else groups
                    val gridState = rememberLazyGridState()
                    val scope = rememberCoroutineScope()
                    var sortMenu by rememberSaveable(destination) { mutableStateOf(false) }
                    var scrubLetter by remember { mutableStateOf<String?>(null) }
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 4.dp), horizontalArrangement = Arrangement.End) {
                            Box {
                                Surface(onClick = { sortMenu = true }, shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant) {
                                    Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Glyph(Symbol.Sort, Modifier.size(15.dp))
                                        Text(albumSort, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                                DropdownMenu(sortMenu, { sortMenu = false }) {
                                    listOf("A-Z", "Recently Added", "Year", "Bit Depth").forEach { option ->
                                        DropdownMenuItem(text = { Text(option) }, onClick = { albumSort = option; sortMenu = false })
                                    }
                                }
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            key(filtered, albumSort) {
                                LazyVerticalGrid(state = gridState, columns = GridCells.Fixed(2), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = LocalDockClearance.current), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                                    gridItems(shown, key = { it.key }) { (key, tracks) ->
                                        AlbumCard(tracks) { onOpen(if (destination == "cue") "cueAlbum" else "album", key) }
                                    }
                                }
                            }
                            if (albumSort == "A-Z") {
                                val letters = remember(shown) {
                                    shown.mapNotNull { e -> e.key.firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' }?.toString() }.distinct().sorted()
                                }
                                if (letters.isNotEmpty()) {
                                    Column(
                                        Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(52.dp).padding(end = 2.dp)
                                            .systemGestureExclusion()
                                            .semantics { contentDescription = "Album index scrubber" }
                                            .pointerInput(letters, shown) {
                                                fun letterAt(y: Float): String = letters[(y / size.height.coerceAtLeast(1) * letters.size).toInt().coerceIn(0, letters.lastIndex)]
                                                fun jump(letter: String) {
                                                    val idx = shown.indexOfFirst { it.key.startsWith(letter, ignoreCase = true) }
                                                    if (idx >= 0) scope.launch { gridState.animateScrollToItem(idx) }
                                                }
                                                awaitPointerEventScope {
                                                    while (true) {
                                                        val event = awaitPointerEvent()
                                                        val change = event.changes.firstOrNull() ?: continue
                                                        when (event.type) {
                                                            androidx.compose.ui.input.pointer.PointerEventType.Press -> {
                                                                change.consume(); val l = letterAt(change.position.y); scrubLetter = l; jump(l)
                                                            }
                                                            androidx.compose.ui.input.pointer.PointerEventType.Move -> {
                                                                if (change.pressed) {
                                                                    change.consume(); val l = letterAt(change.position.y)
                                                                    if (l != scrubLetter) { scrubLetter = l; jump(l) }
                                                                }
                                                            }
                                                            androidx.compose.ui.input.pointer.PointerEventType.Release,
                                                            androidx.compose.ui.input.pointer.PointerEventType.Exit -> scrubLetter = null
                                                        }
                                                    }
                                                }
                                            },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        letters.forEach { letter ->
                                            Text(letter, Modifier.weight(1f).wrapContentSize(Alignment.Center),
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                                                color = if (scrubLetter == letter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    scrubLetter?.let { letter ->
                                        Box(Modifier.align(Alignment.Center).size(56.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                                            Text(letter, style = MaterialTheme.typography.headlineMedium, color = Color.Black)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            "artists" -> {
                val groups = remember(library.tracks) { library.tracks.groupBy { it.artist }.toSortedMap() }
                LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = LocalDockClearance.current)) {
                if (groups.isEmpty()) item { EmptyCollection(stringResource(R.string.artist_empty), stringResource(R.string.artist_help), onAddFolder) }
                items(groups.entries.toList(), key = { it.key }) { (artist, tracks) -> CollectionRow(artist, "${tracks.size} tracks", tracks.first(), Symbol.Person) { onOpen("artist", artist) } }
                }
            }
            "folders" -> LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = LocalDockClearance.current), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    Text(stringResource(R.string.scan_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    Button(onAddFolder, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) { Glyph(Symbol.Plus, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Add Music Folder") }
                    if (library.loading) Text(library.scanMessage.ifBlank { stringResource(R.string.scanning) }, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
                }
                if (!hasPermission) item { PermissionCard(onPermission, onSettings) }
                val deviceTracks = library.tracks.filter { it.folder == "Device audio" }
                if (hasPermission || deviceTracks.isNotEmpty()) item { CollectionRow("Device audio", "${deviceTracks.size} tracks · MediaStore", deviceTracks.firstOrNull(), Symbol.Library) { onOpen("folder", "Device audio") } }
                items(library.folders, key = { it.uri }) { folder ->
                    GlassSurface { Column(Modifier.padding(14.dp)) {
                        CollectionRow(folder.name, "${library.tracks.count { it.folder == folder.uri }} tracks", null, Symbol.Folder) { onOpen("folder", folder.uri) }
                        Text("Folder access saved", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton({ onRemoveFolder(folder.uri) }) { Text("Remove from library") }
                    } }
                }
            }
            "playlists" -> LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 24.dp, bottom = LocalDockClearance.current), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                item { PlaylistCard("Liked Music", library.tracks.filter { it.id in library.favorites }, { onOpen("liked", null) }, liked = true) }
                gridItems(library.playlists.sortedByDescending { it.pinned }, key = { it.id }) { playlist ->
                    PlaylistCard(playlist.name, library.playlistSongs(playlist.id), { onOpen("playlist", playlist.id) }, pinned = playlist.pinned,
                        onLongClick = if (playlist.origin == null) ({ deleteFromDetail = false; pendingDelete = playlist.id to playlist.name }) else null)
                }
            }
            else -> if (displayed.isEmpty()) {
                EmptyCollection(if (destination == "liked") stringResource(R.string.favorites_empty) else stringResource(R.string.nothing_here), if (destination == "liked") stringResource(R.string.star_help) else stringResource(R.string.playlist_help), if (destination in listOf("tracks", "folder")) onAddFolder else null)
            } else LazyColumn(contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = LocalDockClearance.current)) {
                items(displayed, key = { it.id }, contentType = { "track" }) { track ->
                    val active = track.id == currentId
                    LocalTrackRow(track, active, active && playing, if (destination == "ytm") "YTM" else "LOCAL") {
                        onPlay(displayed, track.id)
                    }
                }
            }
        }
    }
}

@Composable
fun LocalTrackRow(track: Track, active: Boolean, playing: Boolean, source: String = "LOCAL", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        CompactCover(track, active && playing)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
            Text("${track.artist} · ${track.formatLabel()}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SourcePill(source)
        Spacer(Modifier.width(6.dp))
        Text(time(track.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CollectionRow(title: String, subtitle: String, track: Track?, symbol: Symbol, album: List<Track>? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (track != null) CoverArt(track, Modifier.size(48.dp), cornerRadius = if (symbol == Symbol.Person) 24.dp else 8.dp, pixels = 128) else GlassSurface(Modifier.size(54.dp)) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Glyph(symbol) } }
        Column(Modifier.weight(1f)) { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (album != null) AlbumHiResMark(album)
        Glyph(Symbol.Chevron, Modifier.size(16.dp))
    }
}

@Composable
fun PermissionCard(onPermission: () -> Unit, onSettings: () -> Unit) {
    GlassSurface { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Discover device audio", style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.permission_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row { TextButton(onPermission) { Text(stringResource(R.string.allow_audio)) }; TextButton(onSettings) { Text("Settings") } }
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

internal enum class LocalFilter { All, Songs, Albums, Artists, Playlists }

/** Local search sections, emitted into the search page's single LazyColumn. */
internal fun androidx.compose.foundation.lazy.LazyListScope.searchResultsItems(
    query: String, songs: List<Track>, library: LibraryState, albumGroups: Map<String, List<Track>>,
    currentId: String?, playing: Boolean,
    onOpen: (String, String?) -> Unit, onPlay: (List<Track>, String) -> Unit,
    filter: LocalFilter, onFilterChange: (LocalFilter) -> Unit,
    onImported: (Track) -> Unit = { onPlay(listOf(it), it.id) },
    onSearchSelect: ((com.sonora.data.RecentSearch) -> Unit)? = null,
) {
    item(key = "local-filter") {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(LocalFilter.entries) { category ->
                FilterChip(selected = category == filter, onClick = { onFilterChange(category) }, label = { Text(category.name, style = MaterialTheme.typography.labelMedium) },
                    shape = RoundedCornerShape(50), border = null, colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant, selectedContainerColor = Color.White,
                        selectedLabelColor = Color.Black, labelColor = MaterialTheme.colorScheme.onSurface))
            }
        }
    }
    val albums = songs.filter { it.album.contains(query, true) }.distinctBy(::albumKey)
    val artists = songs.filter { it.artist.contains(query, true) }.distinctBy { it.artist }
    val playlists = library.playlists.filter { it.name.contains(query, true) }
    val all = filter == LocalFilter.All
    val limit = if (all) 3 else Int.MAX_VALUE
    if ((all || filter == LocalFilter.Albums) && albums.isNotEmpty()) {
        if (all) item(key = "local-albums-heading") { Box(Modifier.padding(horizontal = 24.dp)) { SearchHeading("Albums") { onFilterChange(LocalFilter.Albums) } } }
        items(albums.take(limit), key = { "album:" + albumKey(it) }) { track ->
            val key = albumKey(track)
            val album = albumGroups[key]
            Box(Modifier.padding(horizontal = 24.dp)) {
                CollectionRow(track.album, track.albumArtist.ifBlank { track.artist }, album?.albumCover() ?: track, Symbol.Album, album) { onOpen("album", key) }
            }
        }
    }
    if ((all || filter == LocalFilter.Artists) && artists.isNotEmpty()) {
        if (all) item(key = "local-artists-heading") { Box(Modifier.padding(horizontal = 24.dp)) { SearchHeading("Artists") { onFilterChange(LocalFilter.Artists) } } }
        items(artists.take(limit), key = { "artist:" + it.artist }) { track ->
            Box(Modifier.padding(horizontal = 24.dp)) {
                CollectionRow(track.artist, "Artist", track, Symbol.Person) { onOpen("artist", track.artist) }
            }
        }
    }
    if ((all || filter == LocalFilter.Playlists) && playlists.isNotEmpty()) {
        if (all) item(key = "local-playlists-heading") { Box(Modifier.padding(horizontal = 24.dp)) { SearchHeading("Playlists") { onFilterChange(LocalFilter.Playlists) } } }
        items(playlists.take(limit), key = { "playlist:" + it.id }) { playlist ->
            val tracks = library.playlistSongs(playlist.id)
            Box(Modifier.padding(horizontal = 24.dp)) {
                CollectionRow(playlist.name, "${tracks.size} tracks", tracks.firstOrNull(), Symbol.Library) { onOpen("playlist", playlist.id) }
            }
        }
    }
    if ((all || filter == LocalFilter.Songs) && songs.isNotEmpty()) {
        if (all) item(key = "local-songs-heading") { Box(Modifier.padding(horizontal = 24.dp)) { SearchHeading("Songs") { onFilterChange(LocalFilter.Songs) } } }
        items(songs, key = { "song:" + it.id }) { track ->
            Box(Modifier.padding(horizontal = 24.dp)) {
                LocalTrackRow(track, track.id == currentId, playing) { onPlay(songs, track.id) }
            }
        }
    }
    val empty = when (filter) {
        LocalFilter.All -> songs.isEmpty() && playlists.isEmpty()
        LocalFilter.Albums -> albums.isEmpty()
        LocalFilter.Artists -> artists.isEmpty()
        LocalFilter.Playlists -> playlists.isEmpty()
        LocalFilter.Songs -> songs.isEmpty()
    }
    if (all || filter == LocalFilter.Songs || filter == LocalFilter.Playlists) item(key = "imports") {
        Box(Modifier.padding(horizontal = 24.dp)) {
            ImportedPlaylists(query, songs = all || filter == LocalFilter.Songs, playlists = all || filter == LocalFilter.Playlists,
                emptyMessage = if (empty) stringResource(R.string.no_local) else null, onSearchSelect = onSearchSelect, onPlay = onImported)
        }
    } else if (empty) item {
        Text(stringResource(R.string.no_local), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun DeletePlaylistDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete playlist?") },
        text = { Text("\"$name\" and its song list will be deleted. Your original music files stay in your library.") },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onConfirm) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
    )
}

@Composable private fun SearchHeading(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        Glyph(Symbol.Chevron, Modifier.size(16.dp))
    }
}
