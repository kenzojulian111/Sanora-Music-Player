package com.sonora.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.data.DownloadState
import com.sonora.data.DownloadStage
import com.sonora.data.DownloadTracker
import com.sonora.data.Track
import com.sonora.player.LibraryState
import com.sonora.ui.*
import com.sonora.ui.LocalDockClearance
import com.sonora.ui.theme.LocalReducedEffects

@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onPlay: (List<Track>, String) -> Unit,
    onPlayGroup: (List<Track>, Boolean) -> Unit,
    onAddFolder: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val tracker = remember(context) { DownloadTracker.get(context) }
    val downloads by tracker.downloads.collectAsStateWithLifecycle(emptyMap<String, DownloadState>())
    val library = LibraryState()

    val activeDownloads = downloads.values.filter { it.stage is DownloadStage.Queued || it.stage is DownloadStage.Downloading || it.stage == DownloadStage.Remuxing }
    val completedDownloads = downloads.values.filter { it.stage == DownloadStage.Completed }

    val activeTracks = activeDownloads.mapNotNull { d ->
        library.tracks.firstOrNull { it.id == d.videoId || it.uri == d.uri }
    }
    val completedTracks = completedDownloads.mapNotNull { d ->
        library.tracks.firstOrNull { it.id == d.videoId || it.uri == d.uri }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Symbol.Back, Modifier.width(24.dp).height(24.dp).clickable(onClick = onBack))
            Spacer(Modifier.width(12.dp))
            Text("Downloads", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }

        if (activeDownloads.isEmpty() && completedDownloads.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(vertical = 24.dp)) {
                Glyph(Symbol.Download, Modifier.width(48.dp).height(48.dp))
                Spacer(Modifier.height(16.dp))
                Text("No downloaded songs yet", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(8.dp))
                Text("Downloads from YouTube Music appear here.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            if (activeDownloads.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Active downloads", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text("${activeDownloads.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                LazyColumn(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(activeDownloads, key = { it.videoId }) { download: DownloadState ->
                        DownloadRow(download, activeTracks.firstOrNull { it.id == download.videoId || it.uri == download.uri }, { tracker.cancelDownload(it) }, { tracker.retryDownload(it) })
                    }
                }
            }

            if (completedDownloads.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Completed", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text("${completedDownloads.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                if (completedTracks.isNotEmpty()) {
                    Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ onPlayGroup(completedTracks, false) }, enabled = completedTracks.isNotEmpty(), shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) {
                            Glyph(Symbol.Play, Modifier.width(18.dp).height(18.dp)); Spacer(Modifier.width(8.dp)); Text("Play all")
                        }
                        OutlinedButton({ onPlayGroup(completedTracks, true) }, enabled = completedTracks.isNotEmpty(), shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f)) {
                            Glyph(Symbol.Shuffle, Modifier.width(18.dp).height(18.dp)); Spacer(Modifier.width(8.dp)); Text("Shuffle")
                        }
                    }
                }
                LazyColumn(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 8.dp, bottom = LocalDockClearance.current),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(completedTracks, key = { it.id }) { track: Track ->
                        CompletedTrackRow(track, onPlay, completedDownloads.firstOrNull { d -> d.videoId == track.id || d.uri == track.uri }?.stage == DownloadStage.Remuxing)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(download: DownloadState, track: Track?, onCancel: (String) -> Unit, onRetry: (String) -> Unit) {
    val reduced = LocalReducedEffects.current
    val stage = download.stage
    val percent = when (val s = stage) {
        is DownloadStage.Downloading -> s.percent
        DownloadStage.Remuxing -> 100
        DownloadStage.Completed -> 100
        else -> 0
    }
    val isIndeterminate = stage is DownloadStage.Downloading && ((stage as DownloadStage.Downloading).totalBytes <= 0)
    val bytesRead = when (val s = stage) {
        is DownloadStage.Downloading -> s.bytesRead
        else -> 0L
    }
    val totalBytes = when (val s = stage) {
        is DownloadStage.Downloading -> s.totalBytes
        else -> 0L
    }

    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (download.artworkUri != null) {
            val bitmap = remember(download.artworkUri) {
                android.graphics.BitmapFactory.decodeFile(download.artworkUri)
            }
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), null, Modifier.width(48.dp).height(48.dp).clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            } else {
                GlassSurface(Modifier.width(48.dp).height(48.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Glyph(Symbol.Download, Modifier.width(20.dp).height(20.dp))
                    }
                }
            }
        } else {
            GlassSurface(Modifier.width(48.dp).height(48.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Glyph(Symbol.Download, Modifier.width(20.dp).height(20.dp))
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(download.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(download.artist, download.album).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val stageText = when (stage) {
                is DownloadStage.Downloading -> if (isIndeterminate) "Downloading…" else "${stage.percent}%"
                DownloadStage.Remuxing -> "Remuxing to .opus…"
                DownloadStage.Queued -> "Queued"
                DownloadStage.Completed -> "Completed"
                is DownloadStage.Failed -> "Failed: ${stage.error}"
                DownloadStage.Cancelled -> "Cancelled"
            }
            Text(stageText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (stage is DownloadStage.Downloading || stage == DownloadStage.Remuxing || stage == DownloadStage.Queued) {
                IconButton({ onCancel(download.videoId) }) {
                    Glyph(Symbol.Close, Modifier.width(18.dp).height(18.dp))
                }
            } else if (stage is DownloadStage.Failed) {
                IconButton({ onRetry(download.videoId) }) {
                    Glyph(Symbol.Refresh, Modifier.width(18.dp).height(18.dp))
                }
            }
            if (!isIndeterminate && totalBytes > 0) {
                val animatedProgress by animateFloatAsState(
                    targetValue = percent / 100f,
                    animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.7f, stiffness = 300f),
                    label = "download progress",
                )
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    color = Color(0xFFE3C57E),
                    modifier = Modifier.width(120.dp).height(4.dp),
                )
            } else if (isIndeterminate) {
                CircularProgressIndicator(color = Color(0xFFE3C57E), modifier = Modifier.width(16.dp).height(16.dp))
            }
        }
    }
}

@Composable
private fun CompletedTrackRow(track: Track, onPlay: (List<Track>, String) -> Unit, remuxing: Boolean) {
    Row(
        Modifier.fillMaxWidth().clickable { onPlay(listOf(track), track.id) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val bitmap = rememberCoverBitmap(track, 128)
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), null, Modifier.width(48.dp).height(48.dp).clip(RoundedCornerShape(8.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        } else {
            GlassSurface(Modifier.width(48.dp).height(48.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Glyph(Symbol.Library, Modifier.width(20.dp).height(20.dp))
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${track.artist} · ${track.formatLabel()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (remuxing) {
            Text("Remuxing…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        } else {
            SourcePill("LOCAL")
        }
        Spacer(Modifier.width(6.dp))
        Text(time(track.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Glyph(Symbol.Chevron, Modifier.width(16.dp).height(16.dp))
    }
}
