package com.sonora.ui.library

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.offset
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.data.history.durationLabel
import com.sonora.player.LibraryState
import com.sonora.ui.*
import com.sonora.ui.nowplaying.AmbientArtworkWash
import com.sonora.ui.nowplaying.rememberAmbientArtwork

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
        "playlist" -> library.playlists.firstOrNull { it.id == selection }?.name ?: "Playlist"
        else -> rawTracks.firstOrNull()?.album ?: "Album"
    }
    val artist = rawTracks.firstOrNull()?.albumArtist?.ifBlank { rawTracks.firstOrNull()?.artist.orEmpty() }.orEmpty()
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var selectedSort by remember { mutableStateOf("Track order") }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val filtered = remember(rawTracks, query, selectedSort) {
        val matching = rawTracks.filter { query.isBlank() || it.title.contains(query, true) || it.artist.contains(query, true) }
        when (selectedSort) {
            "Title A–Z" -> matching.sortedBy { it.title.lowercase() }
            "Duration" -> matching.sortedByDescending { it.durationMs }
            "Artist" -> matching.sortedBy { it.artist.lowercase() }
            else -> matching
        }
    }
    val cover = remember(rawTracks) { rawTracks.firstOrNull { it.hasCover() } ?: rawTracks.firstOrNull() }
    val bitmap = rememberCoverBitmap(cover)
    val seed = albumTint(bitmap)
    val tint by animateColorAsState(seed, tween(600), label = "collection tint")
    val ambient = rememberAmbientArtwork(bitmap)
    val ambientScrim = remember { Brush.verticalGradient(
        0f to Color.Black.copy(alpha = .28f), .45f to Color.Black.copy(alpha = .52f), 1f to Color.Black) }
    val listState = rememberLazyListState()
    val collapseDistance = with(androidx.compose.ui.platform.LocalDensity.current) { 108.dp.toPx() }
    val collapse = remember(listState, collapseDistance) { derivedStateOf {
        val header = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "actions" }
        if (header == null) 0f else (1f - header.offset / collapseDistance).coerceIn(0f, 1f)
    } }
    val liked = rawTracks.isNotEmpty() && rawTracks.all { it.id in library.favorites }
    val totalDuration = remember(rawTracks) { rawTracks.sumOf { it.durationMs } }
    val topSubtitle = rawTracks.size.toString() + (if (rawTracks.size == 1) " track" else " tracks") + " · " + durationLabel(totalDuration)
    val topFormat = remember(rawTracks, destination) { when {
        isPlaylist || cover == null -> ""
        rawTracks.any { it.formatLabel() != cover.formatLabel() } -> "Mixed formats"
        else -> (if (destination == "cueAlbum") "CUE Album · " else "") + cover.formatLabel()
    } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.fillMaxSize().drawWithCache {
            val gradient = Brush.verticalGradient(0f to tint, .35f to tint.copy(alpha = .55f), .65f to tint.copy(alpha = .18f), 1f to Color.Black)
            onDrawBehind { drawRect(gradient) }
        })
        // Pre-blurred artwork wash over the tint, fading out with the hero.
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(.62f).graphicsLayer {
            val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else collapseDistance * 4f
            translationY = off * .3f
            alpha = 1f - collapse.value
        }) {
            AmbientArtworkWash(ambient, Modifier.fillMaxSize(), alpha = .42f)
            Box(Modifier.matchParentSize().background(ambientScrim))
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(top = if (searchOpen) 122.dp else 0.dp),
            contentPadding = PaddingValues(bottom = LocalDockClearance.current),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            item(key = "collection-hero") {
                Column(Modifier.fillMaxWidth().graphicsLayer { alpha = 1f - collapse.value }.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!searchOpen) Spacer(Modifier.height(72.dp))
                    if (isPlaylist && playlist?.coverUrl != null) coil.compose.AsyncImage(rememberLibraryArtwork(playlist.coverUrl, CoverSize.Detail), title,
                        Modifier.size(210.dp).clip(RoundedCornerShape(22.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    else if (isPlaylist) PlaylistCollage(rawTracks, Modifier.size(210.dp).clip(RoundedCornerShape(22.dp)))
                    else Box(Modifier.size(210.dp).albumMotion(selection)) {
                        CoverBitmap(bitmap, Modifier.fillMaxSize(), 22.dp)
                        AlbumHiResMark(rawTracks, Modifier.align(Alignment.TopEnd).padding(12.dp))
                    }
                    Spacer(Modifier.height(22.dp))
                    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (!isPlaylist && artist.isNotBlank()) Text(artist, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    playlist?.origin?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xFFE3C57E)) }
                    Text(topSubtitle, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (topFormat.isNotBlank()) Text(topFormat, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(16.dp))
                }
            }
            stickyHeader(key = "actions") {
                CollectionActions(collapse, title, liked, filtered.isNotEmpty(),
                    onPlay = { onPlayAll(filtered, false) }, onShuffle = { onPlayAll(filtered, true) },
                    onFavorite = {
                        if (destination == "liked") onCreatePlaylist()
                        else rawTracks.filter { liked || it.id !in library.favorites }.forEach { onFavorite(it.id) }
                    }, createPlaylist = destination == "liked")
            }
            item { Text("Tracks", Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 10.dp), style = MaterialTheme.typography.titleLarge) }
            if (filtered.isEmpty()) item { Text(if (query.isBlank()) stringResource(R.string.collection_empty) else stringResource(R.string.no_tracks), Modifier.padding(horizontal = 24.dp, vertical = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            itemsIndexed(filtered, key = { _, track -> track.id }) { _, track ->
                CollectionTrackRow(track, track.id == currentId, { onPlay(filtered, track.id) }, onEnqueue, { onInfo(track) })
            }
        }

        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            GlassSurface(Modifier.size(48.dp), onBack, shape = CircleShape) {
                Box(contentAlignment = Alignment.Center) { Glyph(Symbol.Back, Modifier.size(22.dp)) }
            }
            Box {
                GlassSurface(shape = CircleShape) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SymbolButton(Symbol.Search, "Search in " + title, onClick = { searchOpen = !searchOpen; query = "" })
                        Box {
                            SymbolButton(Symbol.Sort, "Sort tracks", onClick = { sortMenu = true })
                            DropdownMenu(sortMenu, { sortMenu = false }) {
                                listOf("Track order", "Title A–Z", "Artist", "Duration").forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { selectedSort = option; sortMenu = false }) }
                            }
                        }
                        Box {
                            SymbolButton(Symbol.More, "More collection options", onClick = { moreMenu = true })
                            DropdownMenu(moreMenu, { moreMenu = false }) {
                                DropdownMenuItem(text = { Text("Play all") }, onClick = { onPlayAll(filtered, false); moreMenu = false })
                                DropdownMenuItem(text = { Text("Shuffle collection") }, onClick = { onPlayAll(filtered, true); moreMenu = false })
                                DropdownMenuItem(text = { Text("Create playlist") }, onClick = { onCreatePlaylist(); moreMenu = false })
                            }
                        }
                    }
                }
            }
        }
        if (searchOpen) {
            OutlinedTextField(query, { query = it }, Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 18.dp).padding(top = 58.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Color.Black, unfocusedContainerColor = Color.Black), placeholder = { Text(stringResource(R.string.search_collection)) }, singleLine = true, shape = RoundedCornerShape(20.dp),
                trailingIcon = { SymbolButton(Symbol.Close, "Close search", { searchOpen = false; query = "" }) })
        }
    }
}

@Composable
private fun CollectionActions(
    progress: State<Float>, title: String, liked: Boolean, enabled: Boolean, onPlay: () -> Unit,
    onShuffle: () -> Unit, onFavorite: () -> Unit, createPlaylist: Boolean,
) {
    val tucked by remember(progress) { derivedStateOf { progress.value >= .98f } }
    // Leave the fixed back button and three menu buttons clear when Play docks.
    Row(Modifier.fillMaxWidth().height(56.dp)
        .drawBehind { drawRect(Color.Black, alpha = .94f * progress.value) }
        .layout { measurable, constraints ->
            val t = progress.value
            val start = (24 - 16 * t).dp.roundToPx()
            val end = (24 + 80 * t).dp.roundToPx()
            val row = measurable.measure(constraints.offset(horizontal = -start - end))
            layout(constraints.maxWidth, row.height) { row.placeRelative(start, 0) }
        },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val flank = Modifier.size(48.dp).graphicsLayer {
            alpha = 1f - progress.value
            scaleX = 1f - .35f * progress.value
            scaleY = scaleX
        }
        if (!tucked) GlassSurface(flank, shape = CircleShape) {
            SymbolButton(Symbol.Shuffle, "Shuffle $title", onShuffle, enabled)
        } else Spacer(Modifier.width(48.dp))
        Button(onPlay, Modifier.weight(1f).height(48.dp), enabled = enabled, shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
            Glyph(Symbol.Play, Modifier.size(17.dp))
            Spacer(Modifier.width(4.dp))
            Text("Play", style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
        if (!tucked) GlassSurface(flank, shape = CircleShape) {
            val remove = liked && !createPlaylist
            SymbolButton(if (remove) Symbol.Star else Symbol.Plus, when {
                createPlaylist -> "Create playlist"
                remove -> "Remove collection from favorites"
                else -> "Add collection to favorites"
            }, onFavorite, enabled || createPlaylist)
        } else Spacer(Modifier.width(48.dp))
    }
}

@Composable
private fun CollectionTrackRow(track: Track, active: Boolean, onPlay: () -> Unit, onEnqueue: (String, Boolean) -> Unit, onInfo: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(start = 24.dp, end = 12.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        CoverArt(track, Modifier.size(46.dp), cornerRadius = 11.dp, pixels=128)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = if (active) MaterialTheme.colorScheme.primary else Color.White)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(time(track.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            SymbolButton(Symbol.More, "Options for " + track.title, onClick = { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Play Next") }, onClick = { onEnqueue(track.id, true); menu = false })
                DropdownMenuItem(text = { Text("Add to Queue") }, onClick = { onEnqueue(track.id, false); menu = false })
                DropdownMenuItem(text = { Text("View Signal Info") }, onClick = { onInfo(); menu = false })
            }
        }
    }
}
