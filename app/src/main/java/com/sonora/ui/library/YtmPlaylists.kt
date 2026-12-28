package com.sonora.ui.library

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.sonora.data.*
import com.sonora.player.*
import com.sonora.ui.*
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.glass.SonoraLiquidGlassSurface

@Composable
internal fun YtmPlaylistCard(playlist: YtmPlaylistCache, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.playlistPress(onClick), verticalArrangement = Arrangement.spacedBy(7.dp)) {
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
            LibraryGlassActions { SymbolButton(Symbol.Back, "Back", onBack) }
            Text("Playlists", Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.headlineMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ytm.accountKey != null) {
                LibraryGlassActions { SymbolButton(Symbol.Refresh, "Refresh YTM playlists", onRefresh, !ytm.loading) }
                Spacer(Modifier.width(8.dp))
            }
            SonoraLiquidGlassSurface(tier = LiquidGlassTier.CHROME) {
                SymbolButton(Symbol.Plus, "Playlist actions", onCreate)
            }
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

@Composable
internal fun YtmPlaylistDetailScreen(state: YtmBrowseUiState, metadata: YtmPlaylistCache?, onBack: () -> Unit,
    onRefresh: () -> Unit, onPlay: (List<Track>, String) -> Unit, onPlayAll: (List<Track>, Boolean) -> Unit, onEnqueue: (Track, Boolean) -> Unit,
    onDeleteYtmPlaylist: suspend (YtmPlaylistCache) -> PlaylistWriteError? = { PlaylistWriteError.UNAVAILABLE }) {
    val context = LocalContext.current.applicationContext
    val tracks = remember(state.songs) { state.songs.map { it.toTrack() } }
    val title = metadata?.title?.takeIf { it.isNotBlank() } ?: state.title.ifBlank { "YouTube Music" }
    val lines = remember(title, state, metadata) { ytmHeaderLines(title, state, metadata) }
    val cover = rememberDetailCover(metadata?.thumbnail, tracks, collage = true)
    val rows = com.sonora.ui.theme.rememberDetailEntrance(tracks.isNotEmpty()).rows
    var moreMenu by remember { mutableStateOf(false) }
    var trackMenu by remember { mutableStateOf<Track?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (moreMenu && metadata != null) PlaylistOptions(title, { moreMenu = false }) {
        Option(stringResource(R.string.playlist_delete_remote), destructive = true) { confirmDelete = true }
    }
    trackMenu?.let { track ->
        PlaylistOptions(track.title, { trackMenu = null }) {
            Option("Play next", Symbol.Next) { onEnqueue(track, true) }
            Option("Add to queue", Symbol.Queue) { onEnqueue(track, false) }
            Option("Download for offline", Symbol.Download) {
                YtmDownloadWorker.enqueue(context, track)
                android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    DetailScreen(title, cover, lines,
        tracks.isNotEmpty(), onBack, { onPlayAll(tracks, false) }, { onPlayAll(tracks, true) },
        toolbar = {
            SymbolButton(Symbol.Refresh, "Refresh playlist", onRefresh, !state.loading)
            if (metadata != null) SymbolButton(Symbol.More, "Playlist options", { moreMenu = true })
        },
        status = {
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFFE3C57E))
            state.error?.let { Text(stringResource(R.string.ytm_refresh), Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                color = Color(0xFFE3C57E), style = MaterialTheme.typography.bodySmall) }
        },
    ) {
        if (tracks.isEmpty() && !state.loading && state.error == null) item {
            Text(stringResource(R.string.collection_empty), Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        itemsIndexed(tracks, key = { index, track -> "$index:" + track.id }) { index, track ->
            DetailTrackRow(rows.getOrNull(index) ?: Modifier, track, track.id == com.sonora.ui.theme.LocalActiveTrack.current,
                onClick = { onPlay(tracks, track.id) }, artwork = {
                    AsyncImage(rememberLibraryArtwork(track.artworkUri, CoverSize.Row), null,
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }) {
                SymbolButton(Symbol.More, "Track actions", { trackMenu = track })
            }
        }
    }
    if (confirmDelete && metadata != null) DeleteYtmPlaylistDialog(
        metadata,
        onDelete = { cache -> onDeleteYtmPlaylist(cache).also { if (it == null) onBack() } },
        onDismiss = { confirmDelete = false },
    )
}
