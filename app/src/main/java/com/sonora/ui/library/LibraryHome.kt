package com.sonora.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import com.sonora.data.Track
import com.sonora.data.DownloadTracker
import com.sonora.player.LibraryState
import com.sonora.ui.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.sonora.ui.nowplaying.PlayerArtwork
import com.sonora.ui.LocalDockClearance
import com.sonora.ui.theme.LocalPureAmoled
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.SonoraTokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryHome(
    library: LibraryState, onSection: (Int) -> Unit, onLiked: () -> Unit,
    onPlaylist: (String) -> Unit, onCreate: () -> Unit, onShowAll: () -> Unit,
    onImportedPlay: (Track) -> Unit,
    onHistory: () -> Unit, onProfile: () -> Unit, profileName: String = "Local Listener", profileAvatar: String? = null,
    ytm: com.sonora.player.YtmLibraryUiState = com.sonora.player.YtmLibraryUiState(),
    onYtm: (String) -> Unit = {}, onRefreshYtm: () -> Unit = {}, onLegacy: (String) -> Unit = {},
) {
    val insights = remember(library.tracks, library.history) { listeningInsights(library.tracks, library.history) }
    val playlists = remember(library.playlists) { library.playlists.sortedByDescending { it.pinned } }
    val context = LocalContext.current.applicationContext
    val importDao = remember(context) { com.sonora.data.LibraryDatabase.get(context).imports() }
    val legacy by remember(importDao) { importDao.observePlaylists() }.collectAsStateWithLifecycle(emptyList())
    val counts = remember(library.tracks, library.folders) {
        listOf(library.tracks.size, library.tracks.distinctBy(::albumKey).size,
            library.tracks.distinctBy { it.artist }.size, library.folders.size,
            library.tracks.filter { it.endFrame != null }.distinctBy(::albumKey).size)
    }
    val heroTrack = insights.song?.track ?: library.tracks.firstOrNull()
    val heroCover = rememberCoverBitmap(heroTrack, 96)
    val heroArt by produceState<PlayerArtwork?>(null, heroCover) {
     value = withContext(Dispatchers.Default) { heroCover?.let { PlayerArtwork.from(it) } }
    }
    val bloomColor = heroArt?.let { SonoraTokens.clampBloomColor(it.palette.surface) } ?: SonoraTokens.Canvas
    val pureAmoled = LocalPureAmoled.current
    val reducedEffects = LocalReducedEffects.current
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(ytm.loading, onRefreshYtm, Modifier.fillMaxSize()) {
    Box(Modifier.fillMaxSize()) {
     if (!pureAmoled && !reducedEffects) Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(bloomColor.copy(alpha = .10f), Color.Transparent), center = Offset(x = 900f, y = 0f), radius = 900f)))
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalDockClearance.current),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(profileName.takeIf { it.isNotBlank() && it != "null" } ?: "Local Listener", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Your library", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("ALL TIME", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.fillMaxWidth().height(194.dp).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp))
                        .background(SonoraTokens.SurfaceFlat)
                        .border(0.75.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .12f), Color.White.copy(alpha = .04f))), RoundedCornerShape(16.dp))
                        .clickable(role = Role.Button, onClick = onHistory)) {
                        if (!reducedEffects) heroArt?.wash?.let { wash ->
                            Image(wash.asImageBitmap(), null, Modifier.align(Alignment.TopEnd).fillMaxWidth(.75f).aspectRatio(1f).graphicsLayer { alpha = .18f }, contentScale = ContentScale.Crop)
                        }
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xFF0B0B0F).copy(alpha = .92f), Color(0xFF0B0B0F).copy(alpha = .72f)))))
                        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Text("LISTENING STATS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column {
                                Text("${insights.listenedMs / 60000}", style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"), maxLines = 1)
                                Text("minutes listened", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("${insights.plays} plays", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BentoTile(Modifier.weight(1f).fillMaxWidth(), { onSection(0) }) {
                            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("ALL TRACKS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${counts[0]}", style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"))
                                }
                                Glyph(Symbol.Library, Modifier.size(20.dp))
                            }
                        }
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BentoTile(Modifier.weight(1f).fillMaxHeight(), { onSection(1) }) {
                                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                    Text("ALBUMS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${counts[1]}", style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"))
                                }
                            }
                            BentoTile(Modifier.weight(1f).fillMaxHeight(), { onSection(2) }) {
                                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                    Text("ARTISTS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${counts[2]}", style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"))
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text("On your device", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                listOf(3 to "Local folders", 5 to "Downloads", 0 to "All tracks", 1 to "Albums", 2 to "Artists", 4 to "CUE albums").forEachIndexed { index, (section, label) ->
                    val isDownloads = section == 5
                    AnimatedVisibility(
                        visible = true,
                        enter = expandVertically(animationSpec = tween(300, delayMillis = index * 50))
                            + fadeIn(animationSpec = tween(200, delayMillis = index * 50))
                    ) {
                        val tracker = if (isDownloads) remember(context) { DownloadTracker.get(context) } else null
                        val count = if (tracker != null) tracker.completed.collectAsStateWithLifecycle(0).value else counts[section]
                        val progress = tracker?.activeProgress?.collectAsStateWithLifecycle(null)?.value
                        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable { onSection(section) },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            CompositionLocalProvider(LocalContentColor provides if (section == 5) Color(0xFFE3C57E) else MaterialTheme.colorScheme.primary) {
                                Glyph(when (section) { 3 -> Symbol.Folder; 5 -> Symbol.Download; 1 -> Symbol.Album; 4 -> Symbol.Queue; 2 -> Symbol.Person; else -> Symbol.Library })
                            }
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                                if (progress != null) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("$progress%", style = MaterialTheme.typography.labelLarge, color = Color(0xFFE3C57E))
                                        Text("· $count", style = MaterialTheme.typography.labelLarge)
                                        Glyph(Symbol.Chevron, Modifier.size(16.dp))
                                    }
                                } else {
                                    Text(count.toString(), style = MaterialTheme.typography.labelLarge)
                                    Glyph(Symbol.Chevron, Modifier.size(16.dp))
                                }
                            }
                        }
                        if (progress != null) {
                            Box(Modifier.fillMaxWidth().padding(start = 40.dp).height(2.dp).background(Color(0xFFE3C57E)))
                        } else if (section != 4) {
                            HorizontalDivider(Modifier.padding(start = 40.dp), thickness = .5.dp, color = Color.White.copy(alpha = .12f))
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Made by you", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onShowAll) { Text("Show all", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                SymbolButton(Symbol.Plus, "Playlist actions", onCreate)
            }
            ytm.error?.let { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFFE3C57E)) }
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    PlaylistCard("Liked Music", library.tracks.filter { it.id in library.favorites }, onLiked, Modifier.width(156.dp), liked = true, countOverride = if (ytm.accountKey != null) ytm.likedCount else null, subtitleOverride = if (ytm.accountKey != null && ytm.likedCount == null) "YTM - Count unavailable" else null)
                }
                items(ytm.cachedPlaylists, key = { "ytm:" + it.browseId }) { playlist ->
                    YtmPlaylistCard(playlist, { onYtm(playlist.browseId) }, Modifier.width(156.dp))
                }
                items(playlists, key = { it.id }) { playlist ->
                    PlaylistCard(playlist.name, library.playlistSongs(playlist.id), { onPlaylist(playlist.id) },
                        Modifier.width(156.dp).animateItem(), pinned = playlist.pinned, coverUrl = playlist.coverUrl, origin = playlist.origin)
                }
                items(legacy, key = { "legacy:" + it.playlistId }) { playlist ->
                    PlaylistCard(playlist.title, emptyList(), { onLegacy(playlist.playlistId) }, Modifier.width(156.dp),
                        coverUrl = playlist.coverUrl, origin = "Imported from Spotify", countOverride = playlist.trackCount)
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
    }
}

@Composable
internal fun LibraryState.playlistSongs(id: String): List<Track> = remember(id, playlistTracks, tracks) {
    val byId = tracks.associateBy { it.id }
    playlistTracks.filter { it.playlistId == id }.sortedBy { it.position }.mapNotNull { byId[it.trackId] }
}

@Composable
private fun BentoTile(modifier: Modifier, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(com.sonora.ui.theme.SonoraTokens.SurfaceFlat)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .05f), Color.White.copy(alpha = .02f))))
            .border(0.75.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .12f), Color.White.copy(alpha = .04f))), RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp),
        content = content,
    )
}

@Composable
fun PlaylistCard(name: String, tracks: List<Track>, onClick: () -> Unit, modifier: Modifier = Modifier, liked: Boolean = false, pinned: Boolean = false, countOverride: Int? = null, coverUrl: String? = null, origin: String? = null, subtitleOverride: String? = null) {
    Column(modifier.clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF211C24))) {
            if (coverUrl != null) coil.compose.AsyncImage(rememberLibraryArtwork(coverUrl, CoverSize.Card), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else PlaylistCollage(tracks, Modifier.fillMaxSize())
            if (liked || pinned) Surface(Modifier.align(Alignment.BottomEnd).padding(9.dp), shape = CircleShape, color = Color.Black.copy(alpha = .65f)) {
                Glyph(if (liked) Symbol.Star else Symbol.Pin, Modifier.padding(8.dp).size(18.dp))
            }
        }
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${countOverride ?: tracks.size} tracks${if (pinned) " · Pinned" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        origin?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xFFE3C57E), maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
