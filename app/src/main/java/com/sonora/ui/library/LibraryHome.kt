package com.sonora.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.player.LibraryState
import com.sonora.ui.*

@Composable
fun LibraryHome(
    library: LibraryState, onSection: (Int) -> Unit, onLiked: () -> Unit,
    onPlaylist: (String) -> Unit, onCreate: () -> Unit, onShowAll: () -> Unit,
    onImportedPlay: (Track) -> Unit,
    onHistory: () -> Unit, onProfile: () -> Unit, profileName: String = "Local Listener", profileAvatar: String? = null,
) {
    val insights = remember(library.tracks, library.history) { listeningInsights(library.tracks, library.history) }
    val playlists = remember(library.playlists) { library.playlists.sortedByDescending { it.pinned } }
    val counts = remember(library.tracks, library.folders) {
        listOf(library.tracks.size, library.tracks.distinctBy(::albumKey).size,
            library.tracks.distinctBy { it.artist }.size, library.folders.size,
            library.tracks.filter { it.endFrame != null }.distinctBy(::albumKey).size)
    }
    val cards = listOf(
        Triple("MINUTES LISTENED", "${insights.listenedMs / 60000}", "${insights.plays} local plays"),
        Triple("TOP SONG", insights.song?.name ?: "Your first favorite", insights.song?.let { "${it.plays} plays · ${it.detail}" } ?: "Start with something you love"),
        Triple("TOP ARTIST", insights.artist?.name ?: "A world of sound", insights.artist?.let { "${it.plays} local plays" } ?: "Your listening story starts here"),
        Triple("TOP ALBUM", insights.album?.name ?: "Front to back", insights.album?.let { "${it.plays} plays · ${it.detail}" } ?: "Rediscover your collection"),
    )
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalDockClearance.current),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(profileName.ifBlank { "Local Listener" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Library", style = MaterialTheme.typography.headlineLarge)
                }
                GlassSurface {
                    Row(Modifier.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        SymbolButton(Symbol.History, "Listening history", onHistory)
                        IconButton(onProfile) {
                            ProfileAvatar(profileAvatar, Modifier.size(30.dp))
                        }
                    }
                }
            }
        }
        item {
            ImportedPlaylists(onPlay = onImportedPlay)
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Listening experience", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("ALL TIME", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    cards.forEachIndexed { i, (label, value, detail) -> item {
                        StatCard(label, value, detail, i, onHistory)
                    } }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text("On your device", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                listOf(3 to "Local folders (SAF)", 0 to "All tracks", 1 to "Albums", 2 to "Artists", 4 to "CUE albums").forEach { (section, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable { onSection(section) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
                            Glyph(when (section) { 3 -> Symbol.Folder; 1, 4 -> Symbol.Album; 2 -> Symbol.Person; else -> Symbol.Library })
                        }
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                            Text(counts[section].toString(), style = MaterialTheme.typography.labelLarge)
                            Glyph(Symbol.Chevron, Modifier.size(16.dp))
                        }
                    }
                    if (section != 4) HorizontalDivider(Modifier.padding(start = 40.dp), thickness = .5.dp, color = Color.White.copy(alpha = .12f))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Made by you", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onShowAll) { Text("Show all", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                SymbolButton(Symbol.Plus, "Create local playlist", onCreate)
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    PlaylistCard("Liked Music", library.tracks.filter { it.id in library.favorites }, onLiked, Modifier.width(156.dp), liked = true)
                }
                items(playlists, key = { it.id }) { playlist ->
                    PlaylistCard(playlist.name, library.playlistSongs(playlist.id), { onPlaylist(playlist.id) },
                        Modifier.width(156.dp).animateItem(), pinned = playlist.pinned)
                }
                item {
                    Column(Modifier.width(156.dp).clickable(onClick = onCreate), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        GlassSurface(Modifier.fillMaxWidth().aspectRatio(1f), shape = RoundedCornerShape(12.dp)) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Glyph(Symbol.Plus, Modifier.size(32.dp)) }
                        }
                        Text("New playlist", style = MaterialTheme.typography.titleMedium)
                        Text("Make it yours", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun LibraryState.playlistSongs(id: String): List<Track> = remember(id, playlistTracks, tracks) {
    val byId = tracks.associateBy { it.id }
    playlistTracks.filter { it.playlistId == id }.sortedBy { it.position }.mapNotNull { byId[it.trackId] }
}

@Composable
private fun StatCard(label: String, value: String, detail: String, index: Int, onClick: () -> Unit) {
    val colors = listOf(Color(0xFF30291A), Color(0xFF292A2D), Color(0xFF323033), Color(0xFF302B20))
    GlassSurface(Modifier.width(248.dp).height(180.dp), onClick) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(colors[index], Color(0xFF161618))))) {
            androidx.compose.foundation.Canvas(Modifier.align(Alignment.TopEnd).size(126.dp)) {
                repeat(4) { i -> drawCircle(Color.White.copy(alpha = .035f), (size.width * (.28f + i * .16f)), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())) }
            }
            Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFFE9DAB9))
                val valueStyle = when { index == 0 -> MaterialTheme.typography.displayLarge; value.length > 16 -> MaterialTheme.typography.titleLarge; value.length > 10 -> MaterialTheme.typography.headlineSmall; else -> MaterialTheme.typography.headlineMedium }
                Text(value, style = valueStyle, maxLines = 2, overflow = TextOverflow.Ellipsis, softWrap = true)
                Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Color(0xFFBEB6C0))
            }
        }
    }
}

@Composable
fun PlaylistCard(name: String, tracks: List<Track>, onClick: () -> Unit, modifier: Modifier = Modifier, liked: Boolean = false, pinned: Boolean = false) {
    Column(modifier.clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF211C24))) {
            PlaylistCollage(tracks, Modifier.fillMaxSize())
            if (liked || pinned) Surface(Modifier.align(Alignment.BottomEnd).padding(9.dp), shape = CircleShape, color = Color.Black.copy(alpha = .65f)) {
                Glyph(if (liked) Symbol.Star else Symbol.Pin, Modifier.padding(8.dp).size(18.dp))
            }
        }
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${tracks.size} tracks${if (pinned) " · Pinned" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable internal fun PlaylistCollage(tracks: List<Track>, modifier: Modifier) {
    val covers = remember(tracks) { tracks.distinctBy(::albumKey).take(4) }
    Box(modifier) {
        if (covers.size < 4) CoverArt(covers.firstOrNull(), Modifier.fillMaxSize(), cornerRadius = 0.dp)
        else Column(Modifier.fillMaxSize()) {
            repeat(2) { row -> Row(Modifier.weight(1f)) { repeat(2) { col ->
                CoverArt(covers[row * 2 + col], Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp)
            } } }
        }
    }
}
