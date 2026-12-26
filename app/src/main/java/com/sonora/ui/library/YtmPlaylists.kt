package com.sonora.ui.library

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.sonora.data.*
import com.sonora.player.*
import com.sonora.ui.*
import com.sonora.ui.nowplaying.AmbientArtworkWash
import com.sonora.ui.nowplaying.rememberAmbientArtwork

@Composable
internal fun YtmPlaylistCard(playlist: YtmPlaylistCache, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF211C24))) {
            AsyncImage(rememberLibraryArtwork(playlist.thumbnail, CoverSize.Card), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { SourcePill("YTM") }
        }
        Text(playlist.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(playlist.trackCount?.let { "$it tracks · YTM" } ?: "YouTube Music",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AllPlaylistsScreen(library: LibraryState, ytm: YtmLibraryUiState, onBack: () -> Unit,
    onLiked: () -> Unit, onPlaylist: (String) -> Unit, onYtm: (String) -> Unit, onCreate: () -> Unit, onRefresh: () -> Unit,
    onLegacy: (String) -> Unit, onDeletePlaylist: (String) -> Unit = {}) {
    var filter by remember { mutableStateOf("All") }
    var pendingDelete by remember { mutableStateOf<Pair<String, String>?>(null) }
    pendingDelete?.let { (id, name) ->
        DeletePlaylistDialog(name, { pendingDelete = null }) {
            onDeletePlaylist(id)
            pendingDelete = null
        }
    }
    val context = LocalContext.current.applicationContext
    val dao = remember(context) { LibraryDatabase.get(context).imports() }
    val legacy by remember(dao) { dao.observePlaylists() }.collectAsStateWithLifecycle(emptyList())
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            SymbolButton(Symbol.Back, "Back", onBack)
            Text("Playlists", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            if (ytm.accountKey != null) SymbolButton(Symbol.Refresh, "Refresh YTM playlists", onRefresh, !ytm.loading)
            SymbolButton(Symbol.Plus, "Playlist actions", onCreate)
        }
        Row(Modifier.padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("All", "YTM", "Local").forEach { option -> FilterChip(filter == option, { filter = option }, label = { Text(option) }) }
        }
        ytm.error?.let { Text(stringResource(R.string.ytm_refresh), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFFE3C57E)) }
        PullToRefreshBox(ytm.loading, onRefresh, Modifier.weight(1f)) {
            LazyVerticalGrid(GridCells.Adaptive(140.dp), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = LocalDockClearance.current),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (filter == "All" || (filter == "YTM" && ytm.accountKey != null) || (filter == "Local" && ytm.accountKey == null)) item(key = "likes") {
                    PlaylistCard("Liked Music", library.tracks.filter { it.id in library.favorites }, onLiked, liked = true, countOverride = if (ytm.accountKey != null) ytm.likedCount else null, subtitleOverride = if (ytm.accountKey != null && ytm.likedCount == null) "YTM - Count unavailable" else null)
                }
                if (filter != "Local") items(ytm.cachedPlaylists, key = { "ytm:" + it.browseId }) {
                    YtmPlaylistCard(it, { onYtm(it.browseId) })
                }
                if (filter != "YTM") {
                    items(library.playlists.sortedByDescending { it.pinned }, key = { it.id }) { playlist ->
                        PlaylistCard(playlist.name, library.playlistSongs(playlist.id), { onPlaylist(playlist.id) }, pinned = playlist.pinned,
                            coverUrl = playlist.coverUrl, origin = playlist.origin,
                            onLongClick = if (playlist.origin == null) ({ pendingDelete = playlist.id to playlist.name }) else null)
                    }
                    items(legacy, key = { "legacy:" + it.playlistId }) { playlist ->
                        PlaylistCard(playlist.title, emptyList(), { onLegacy(playlist.playlistId) },
                            coverUrl = playlist.coverUrl, origin = "Imported from Spotify", countOverride = playlist.trackCount)
                    }
                    item(key = "new") {
                        OutlinedButton(onCreate, Modifier.fillMaxWidth().aspectRatio(1f), shape = RoundedCornerShape(12.dp)) { Text("+ New playlist") }
                    }
                }
            }
        }
    }
}

/**
 * Header lines without the duplicated track count: the raw subtitle already
 * embeds it ("Kenzo Julian (kenjo) • 42 tracks"), so the owner is split off
 * and the count is rendered once from the authoritative track list.
 */
internal fun playlistHeaderLines(subtitle: String?, sourceLabel: String, trackCount: Int): List<String> {
    val countLabel = if (trackCount == 1) "1 track" else "$trackCount tracks"
    val owner = subtitle?.split("•", "·")?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() && it != sourceLabel }
    return if (owner != null) listOf("$owner · $sourceLabel", countLabel)
        else listOf("$sourceLabel · $countLabel")
}

@Composable
internal fun YtmPlaylistDetailScreen(state: YtmBrowseUiState, metadata: YtmPlaylistCache?, onBack: () -> Unit,
    onRefresh: () -> Unit, onPlay: (List<Track>, String) -> Unit, onPlayAll: (List<Track>, Boolean) -> Unit, onEnqueue: (Track, Boolean) -> Unit) {
    val context = LocalContext.current.applicationContext
    val tracks = remember(state.songs) { state.songs.map { it.toTrack() } }
    val title = metadata?.title ?: state.title.ifBlank { "YouTube Music" }
    val listState = rememberLazyListState()
    val heroFadePx = with(LocalDensity.current) { 420.dp.toPx() }
    val scrolled by remember(listState, heroFadePx) { derivedStateOf {
        listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > heroFadePx * .55f
    } }
    val barProgress by animateFloatAsState(if (scrolled) 1f else 0f, tween(180), label = "playlist top bar")
    val coverBitmap = rememberCoverBitmap(tracks.firstOrNull(), 96)
    val ambient = rememberAmbientArtwork(coverBitmap)
    val backdropScrim = remember { Brush.verticalGradient(
        0f to Color.Black.copy(alpha = .30f), .45f to Color.Black.copy(alpha = .52f), 1f to Color.Black) }
    val topScrim = remember { Brush.verticalGradient(listOf(Color.Black.copy(alpha = .38f), Color.Transparent)) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(.62f).graphicsLayer {
            val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else heroFadePx
            translationY = off * .3f
            alpha = 1f - (off / heroFadePx).coerceIn(0f, 1f)
        }) {
            AmbientArtworkWash(ambient, Modifier.fillMaxSize())
            Box(Modifier.matchParentSize().background(backdropScrim))
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(88.dp).background(topScrim))
        }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.matchParentSize().background(Color(0xFF0A0A0D).copy(alpha = .88f * barProgress)))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SymbolButton(Symbol.Back, "Back", onBack)
                Text(title, Modifier.weight(1f).graphicsLayer { alpha = barProgress }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                SymbolButton(Symbol.Refresh, "Refresh playlist", onRefresh, !state.loading)
            }
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFFE3C57E))
        state.error?.let { Text(stringResource(R.string.ytm_refresh), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Color(0xFFE3C57E), style = MaterialTheme.typography.bodySmall) }
        LazyColumn(state = listState, modifier = Modifier.weight(1f), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = LocalDockClearance.current), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(rememberLibraryArtwork(metadata?.thumbnail ?: tracks.firstOrNull()?.artworkUri, CoverSize.Detail),
                        title, Modifier.size(200.dp).shadow(14.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).border(1.dp, Color.White.copy(.12f), RoundedCornerShape(18.dp)), contentScale = ContentScale.Crop)
                    Text(title, Modifier.fillMaxWidth().padding(top = 16.dp), style = MaterialTheme.typography.headlineMedium)
                    playlistHeaderLines(metadata?.subtitle, "YouTube Music", tracks.size).forEachIndexed { i, line ->
                        Text(line, Modifier.fillMaxWidth().padding(top = if (i == 0) 6.dp else 2.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ onPlayAll(tracks, false) }, Modifier.weight(1f), enabled = tracks.isNotEmpty()) { Text("Play") }
                        OutlinedButton({ onPlayAll(tracks, true) }, Modifier.weight(1f), enabled = tracks.isNotEmpty(),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(.15f)),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White.copy(.09f), contentColor = Color.White)) { Text("Shuffle") }
                    }
                }
            }
            items(tracks, key = { it.id }) { track ->
                var more by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().clickable { onPlay(tracks, track.id) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(rememberLibraryArtwork(track.artworkUri, CoverSize.Row), null,
                        Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box {
                        SymbolButton(Symbol.More, "Track actions", { more = true })
                        DropdownMenu(more, { more = false }) {
                            DropdownMenuItem(text = { Text("Play next") }, onClick = { more = false; onEnqueue(track, true) })
                            DropdownMenuItem(text = { Text("Add to queue") }, onClick = { more = false; onEnqueue(track, false) })
                            DropdownMenuItem(text = { Text("Download for offline") }, onClick = {
                                more = false; YtmDownloadWorker.enqueue(context, track)
                                android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
                            })
                        }
                    }
                }
            }
        }
    }
    }
}
