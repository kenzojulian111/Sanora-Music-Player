package com.sonora.ui.library

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.core.graphics.get
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.data.history.durationLabel
import com.sonora.player.LibraryState
import com.sonora.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    val isPlaylist = destination == "playlist" || destination == "liked"
    val rawTracks = remember(destination, selection, library) {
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
            else -> matching.sortedWith(compareBy<Track> { it.discNumber ?: 0 }.thenBy { it.trackNumber ?: Int.MAX_VALUE }.thenBy { it.title })
        }
    }
    val cover = rawTracks.firstOrNull()
    val bitmap = rememberCoverBitmap(cover)
    val palette by produceState(Color(0xFF29334B), bitmap) {
        value = withContext(Dispatchers.Default) {
            if (bitmap == null) Color(0xFF29334B) else {
                var red = 0L; var green = 0L; var blue = 0L; var count = 0
                for (y in 0 until bitmap.height step maxOf(1, bitmap.height / 20)) for (x in 0 until bitmap.width step maxOf(1, bitmap.width / 20)) {
                    val pixel = bitmap[x, y]; red += (pixel shr 16) and 255; green += (pixel shr 8) and 255; blue += pixel and 255; count++
                }
                Color((red / count / 255f * .56f).coerceIn(.04f, .52f), (green / count / 255f * .56f).coerceIn(.04f, .52f), (blue / count / 255f * .56f).coerceIn(.04f, .52f))
            }
        }
    }
    val listState = rememberLazyListState()
    var playCenterY by remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    var chromeBottomY by remember { mutableFloatStateOf(0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dockThreshold = with(density) { 16.dp.toPx() }
    val docked by remember(dockThreshold) { derivedStateOf { playCenterY <= chromeBottomY + dockThreshold } }
    val dockAlpha by animateFloatAsState(if (docked) 1f else 0f, sheetSpring, label = "collection-play-dock")
    val liked = rawTracks.isNotEmpty() && rawTracks.all { it.id in library.favorites }
    val totalDuration = rawTracks.sumOf { it.durationMs }
    val topSubtitle = rawTracks.size.toString() + " tracks · " + durationLabel(totalDuration)
    val topFormat = if (destination == "cueAlbum") "CUE Album · " + artist else cover?.formatLabel().orEmpty()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        bitmap?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.fillMaxSize().blur(48.dp).alpha(.42f), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(palette.copy(alpha = .82f), palette.copy(alpha = .28f), Color.Black.copy(alpha = .97f), Color.Black))))
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 148.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            item(key = "collection-hero") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(72.dp))
                    if (isPlaylist) PlaylistCollage(rawTracks, Modifier.size(210.dp)) else CoverArt(cover, Modifier.size(210.dp), cornerRadius = 28.dp)
                    Spacer(Modifier.height(22.dp))
                    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text(topSubtitle, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (topFormat.isNotBlank()) Text(topFormat, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 26.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(48.dp).graphicsLayer { alpha = 1f - dockAlpha }) { CircleAction(Symbol.Shuffle, "Shuffle " + title) { onPlayAll(filtered, true) } }
                        Button(
                            onClick = { if (filtered.isNotEmpty()) onPlay(filtered, filtered.first().id) },
                            enabled = filtered.isNotEmpty() && !docked,
                            modifier = Modifier.weight(1f).height(48.dp).onGloballyPositioned { coordinates ->
                                playCenterY = coordinates.positionInRoot().y + coordinates.size.height / 2f
                            }.graphicsLayer { alpha = 1f - dockAlpha },
                            shape = RoundedCornerShape(28.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black, disabledContainerColor = Color.White, disabledContentColor = Color.Black),
                        ) {
                            Glyph(Symbol.Play, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Play", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                        }
                        Box(Modifier.size(48.dp).graphicsLayer { alpha = 1f - dockAlpha }) {
                            CircleAction(if (liked) Symbol.Star else Symbol.Plus, if (liked) "Remove collection from favorites" else "Add collection to favorites") {
                                rawTracks.forEach { onFavorite(it.id) }
                            }
                        }
                    }
                }
            }
            item { Text("Tracks", Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 10.dp), style = MaterialTheme.typography.titleLarge) }
            if (filtered.isEmpty()) item { Text(if (query.isBlank()) "This collection is empty." else "No matching tracks.", Modifier.padding(horizontal = 24.dp, vertical = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            itemsIndexed(filtered, key = { _, track -> track.id }) { _, track ->
                CollectionTrackRow(track, track.id == currentId, { onPlay(rawTracks, track.id) }, onEnqueue, { onInfo(track) })
            }
        }

        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(56.dp).padding(horizontal = 14.dp)
                .onGloballyPositioned { coordinates -> chromeBottomY = coordinates.positionInRoot().y + coordinates.size.height },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(onClick = onBack, modifier = Modifier.size(46.dp), shape = CircleShape, color = Color.Black.copy(alpha = .42f), border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .1f))) {
                Box(contentAlignment = Alignment.Center) { Glyph(Symbol.Back, Modifier.size(22.dp)) }
            }
            Box {
                Surface(shape = RoundedCornerShape(28.dp), color = Color(0xC71C1C1E), border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .1f))) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SymbolButton(Symbol.Search, "Search in " + title, onClick = { searchOpen = !searchOpen })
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
        Button(
            onClick = { filtered.firstOrNull()?.let { onPlay(filtered, it.id) } },
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).width(112.dp).height(40.dp).graphicsLayer {
                alpha = dockAlpha
                translationY = (1f - dockAlpha) * 12.dp.toPx()
                scaleX = .88f + .12f * dockAlpha
                scaleY = scaleX
            },
            enabled = docked && filtered.isNotEmpty(),
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black, disabledContainerColor = Color.White, disabledContentColor = Color.Black),
        ) {
            Glyph(Symbol.Play, Modifier.size(16.dp)); Spacer(Modifier.width(5.dp)); Text("Play", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
        }
        if (searchOpen) {
            OutlinedTextField(query, { query = it }, Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 18.dp).padding(top = 58.dp),
                placeholder = { Text("Search this collection") }, singleLine = true, shape = RoundedCornerShape(20.dp),
                trailingIcon = { SymbolButton(Symbol.Close, "Close search", { searchOpen = false; query = "" }) })
        }
    }
}

@Composable
private fun CircleAction(symbol: Symbol, label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = Modifier.fillMaxSize(), shape = CircleShape, color = Color.White.copy(alpha = .1f), border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = .1f))) {
        Box(contentAlignment = Alignment.Center) { SymbolButton(symbol, label, onClick) }
    }
}

@Composable
private fun PlaylistCollage(tracks: List<Track>, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(28.dp))) {
        repeat(2) { row -> Row(Modifier.weight(1f)) {
            repeat(2) { column -> CoverArt(tracks.getOrNull(row * 2 + column), Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp) }
        } }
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
