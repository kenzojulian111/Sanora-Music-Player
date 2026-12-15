package com.sonora.ui.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.player.LibraryState
import com.sonora.ui.*
import com.sonora.ui.library.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.lazy.rememberLazyListState
import java.time.Year

@Composable
fun HomeScreen(
    library: LibraryState, onWrapped: () -> Unit, onProfile: () -> Unit,
    onPlay: (List<Track>) -> Unit, onTrack: (String) -> Unit, onAlbum: (String) -> Unit,
    onEnqueue: (String, Boolean) -> Unit, onInfo: (Track) -> Unit, onAddFolder: () -> Unit,
    profileAvatar: String?, currentId: String?, playing: Boolean, onAlbums: () -> Unit,
) {
    val recent = remember(library.history, library.tracks) { recentTracks(library) }
    val mostPlayed = remember(library.history, library.tracks) { mostPlayedTracks(library) }
    val albumGroups = remember(library.tracks) { library.tracks.groupBy(::albumKey) }
    val albums = remember(albumGroups) { albumGroups.values.sortedBy { it.first().album } }
    fun albumOf(track: Track?) = track?.let { albumGroups[albumKey(it)] }.orEmpty()
    val release = remember(library.tracks) { recentRelease(library.tracks) }
    val hires = remember(library.tracks) { spotlight(library.tracks, release) }
    var moodMessage by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalDockClearance.current), verticalArrangement = Arrangement.spacedBy(28.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(androidx.compose.ui.res.painterResource(com.sonora.R.drawable.sonora_logo), null, Modifier.size(34.dp))
                Text("SONORA", Modifier.padding(start = 7.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Surface(onClick = onWrapped, shape = CircleShape, color = Color(0xFF282318), border = BorderStroke(1.dp, Color(0xFF6B5833))) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("WRAPPED '${Year.now().value.toString().takeLast(2)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Glyph(Symbol.Chevron, Modifier.padding(start = 4.dp).size(12.dp))
                    }
                }
                Spacer(Modifier.width(8.dp))
                IconButton(onProfile, Modifier.size(42.dp)) { ProfileAvatar(profileAvatar, Modifier.size(38.dp)) }
            }
        }
        item {
            SectionTitle("Top picks for you")
            val picks = rememberLazyListState()
            LazyRow(state = picks, flingBehavior = rememberSnapFlingBehavior(picks, SnapPosition.Start),
                contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                item { FeatureCard("NEW IN YOUR LIBRARY", release?.album ?: "Your collection starts here",
                    release?.let { listOfNotNull(it.year?.take(4), it.bitDepth?.let { b -> "$b-bit" }, it.artist).joinToString(" · ") } ?: "Add music from your device",
                    albumOf(release), Color(0xFF3B3323)) { if (release == null) onAddFolder() else onAlbum(albumKey(release)) } }
                item { FeatureCard("HI-RES SPOTLIGHT", hires?.album ?: "Every detail matters",
                    hires?.let { "${it.formatLabel()} · ${it.artist}" } ?: "Add a 24-bit / 96 kHz album", albumOf(hires), Color(0xFF25443F)) { if (hires == null) onAddFolder() else onAlbum(albumKey(hires)) } }
                item { FeatureCard("MOST PLAYED MIX", "On repeat.\nFor a reason.", if (mostPlayed.isEmpty()) "Your favorites will find a home here" else "${mostPlayed.size} tracks you keep coming back to",
                    mostPlayed, Color(0xFF39302A)) { if (mostPlayed.isNotEmpty()) onPlay(mostPlayed) else moodMessage = "Listen to a local track for at least 15 seconds to start your mix." } }
            }
        }
        item {
            ImportedPlaylists { onPlay(listOf(it)) }
        }
        item {
            SectionTitle("Recents")
            if (recent.isEmpty()) Text("Tracks you listen to appear here.", Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            else {
                val columns = remember(recent) { recent.chunked(4) }
                val pager = rememberPagerState(pageCount = { columns.size })
                HorizontalPager(pager, contentPadding = PaddingValues(horizontal = 24.dp), pageSpacing = 16.dp, modifier = Modifier.fillMaxWidth().height((64 * minOf(4, recent.size) - 8).dp)) { page ->
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        columns[page].forEach { t -> key(t.id) { RecentRow(t, currentId == t.id, playing, { onTrack(t.id) }, { next -> onEnqueue(t.id, next) }, { onInfo(t) }) } }
                    }
                }
                if (columns.size > 1) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center) { repeat(columns.size) { i -> Box(Modifier.padding(horizontal = 3.dp).size(4.dp).clip(CircleShape).background(if (pager.currentPage == i) Color.White else Color(0xFF45454C))) } }
            }
        }
        item {
            SectionTitle("Find your mood")
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(LocalMoods, key = { it.name }) { mood ->
                    val matches = remember(library.tracks, library.playlists, library.playlistTracks, library.favorites, library.history, mood) { moodTracks(library, mood) }
                    Surface(onClick = { if (matches.isEmpty()) moodMessage = "Add local music to build your " + mood.name.lowercase() + " mix." else onPlay(matches) },
                        modifier = Modifier.size(140.dp), color = Color(mood.color), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            MoodArt(mood.name, Modifier.size(45.dp))
                            Column { Text(mood.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White); Text(if (matches.isNotEmpty()) matches.size.toString() + " tracks" else mood.description, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .8f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Albums & singles", Modifier.weight(1f).padding(start = 24.dp), style = MaterialTheme.typography.titleLarge)
                TextButton(onAlbums) { Text("Show all") }
            }
            if (albums.isEmpty()) TextButton(onAddFolder, Modifier.padding(horizontal = 16.dp)) { Text("Add your first music folder") }
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(albums, key = { albumKey(it.first()) }) { album ->
                    AlbumCard(album, Modifier.width(156.dp)) { onAlbum(albumKey(album.first())) }

                }
            }
        }
    }
    moodMessage?.let { message -> AlertDialog(onDismissRequest = { moodMessage = null }, title = { Text("Your local collection") }, text = { Text(message) }, confirmButton = { TextButton({ moodMessage = null }) { Text("Done") } }) }
}

@Composable private fun SectionTitle(title: String) { Text(title, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 14.dp), style = MaterialTheme.typography.titleLarge) }

@Composable private fun FeatureCard(eyebrow: String, title: String, subtitle: String, tracks: List<Track>, tint: Color, onClick: () -> Unit) {
    val cover = remember(tracks) { if (tracks.isEmpty()) null else tracks.albumCover() }
    Surface(onClick = onClick, modifier = Modifier.width(220.dp).height(280.dp), shape = RoundedCornerShape(16.dp), color = tint) {
        Box {
            CoverArt(cover, Modifier.fillMaxSize(), cornerRadius = 0.dp)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .38f to Color.Transparent, .72f to Color.Black.copy(alpha = .65f), 1f to Color.Black.copy(alpha = .92f))))
            AlbumHiResMark(tracks, Modifier.align(Alignment.TopStart).padding(10.dp))
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(eyebrow, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .8f))
                Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis, color = Color.White)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = .75f))
            }
        }
    }
}

@Composable private fun RecentRow(track: Track, active: Boolean, playing: Boolean, onPlay: () -> Unit, onEnqueue: (Boolean) -> Unit, onInfo: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).combinedClickable(onClick = onPlay, onLongClick = { menu = true }), verticalAlignment = Alignment.CenterVertically) {
        CompactCover(track, active && playing)
        SourcePill("LOCAL")
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(track.title, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            SymbolButton(Symbol.More, "Options for ${track.title}", { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Play Next") }, onClick = { onEnqueue(true); menu = false })
                DropdownMenuItem(text = { Text("Add to Queue") }, onClick = { onEnqueue(false); menu = false })
                DropdownMenuItem(text = { Text("View Signal Info") }, onClick = { onInfo(); menu = false })
            }
        }
    }
}

@Composable private fun MoodArt(name: String, modifier: Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(2.dp.toPx()); val c = Color.White.copy(alpha = .9f); val w = size.width; val h = size.height
        when (name) {
            "Energy" -> drawPath(Path().apply { moveTo(w*.55f, 0f); lineTo(w*.18f, h*.58f); lineTo(w*.48f, h*.58f); lineTo(w*.4f, h); lineTo(w*.84f, h*.35f); lineTo(w*.55f, h*.35f); close() }, c, style = stroke)
            "Relax" -> repeat(3) { i -> drawArc(c, 0f, 180f, false, Offset(w*.05f, h*(.05f+i*.22f)), androidx.compose.ui.geometry.Size(w*.9f, h*.48f), style = stroke) }
            "Chill" -> { drawCircle(c, w*.26f, Offset(w*.5f,h*.45f), style = stroke); drawLine(c, Offset(w*.12f,h*.8f), Offset(w*.88f,h*.8f), 2.dp.toPx()) }
            else -> { drawArc(c, 45f, 270f, false, Offset(w*.12f,h*.08f), androidx.compose.ui.geometry.Size(w*.7f,h*.78f), style = stroke); drawCircle(c,w*.045f,Offset(w*.8f,h*.18f)); drawCircle(c,w*.025f,Offset(w*.95f,h*.45f)) }
        }
    }
}
