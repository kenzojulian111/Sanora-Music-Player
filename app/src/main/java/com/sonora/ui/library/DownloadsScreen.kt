package com.sonora.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.room.withTransaction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.data.DownloadState
import com.sonora.data.DownloadStage
import com.sonora.data.DownloadTracker
import com.sonora.data.Track
import com.sonora.data.LibraryDatabase
import com.sonora.data.downloadedTracks
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    val downloads by tracker.downloads.collectAsStateWithLifecycle(emptyMap())
    val db = remember(context) { LibraryDatabase.get(context) }
    val completedTracks by remember(db) {
        val cache = db.cache()
        cache.observeDownloads().combine(cache.observeIndexedDownloads()) { records, indexed ->
            downloadedTracks(indexed.map { it.track() }, records)
        }.flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(emptyList())
    val folders by remember(db) { db.library().observeFolders() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var deleteError by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Track?>(null) }

    val visibleJobs = remember(downloads) {
        downloads.values.filter { it.stage != DownloadStage.Completed && it.stage != DownloadStage.Cancelled }
    }
    if (deleting != null) AlertDialog(onDismissRequest = { deleting = null },
        title = { Text("Delete download?") }, text = { Text("Remove this downloaded audio file from your device?") },
        confirmButton = { TextButton({
            val target = deleting ?: return@TextButton
            deleting = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val uri = android.net.Uri.parse(target.uri)
                        val aliases = com.sonora.data.downloadUriAliases(context, target.uri).toList()
                        val removed = if (android.provider.DocumentsContract.isDocumentUri(context, uri))
                            android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
                        else context.contentResolver.delete(uri, null, null) > 0
                        check(removed) { "Cannot delete this file. Check folder access." }
                        db.withTransaction {
                            db.cache().removeDownload(target.uri)
                            db.library().remove(db.cache().indexedIds(aliases))
                        }
                    }
                } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (e: Exception) { deleteError = e.message }
            }
        }) { Text("Delete") } }, dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Symbol.Back, Modifier.width(24.dp).height(24.dp).clickable(onClick = onBack))
            Spacer(Modifier.width(12.dp))
            Text("Downloads", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 16.dp, bottom = LocalDockClearance.current),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { DownloadStorageCard(folders) }
            deleteError?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            if (visibleJobs.isNotEmpty()) item { Text("Active downloads", style = MaterialTheme.typography.titleMedium) }
            items(visibleJobs, key = { "job:" + it.videoId }) { download ->
                DownloadRow(download, tracker::cancelDownload, tracker::retryDownload)
            }
            if (completedTracks.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(Symbol.Download, Modifier.size(40.dp))
                    Text("No downloaded songs yet", style = MaterialTheme.typography.titleMedium)
                    Text("Downloads saved by SONORA appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                item {
                    Text("Completed · " + completedTracks.size, style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ onPlayGroup(completedTracks, false) }, Modifier.weight(1f)) { Text("Play all") }
                        OutlinedButton({ onPlayGroup(completedTracks, true) }, Modifier.weight(1f)) { Text("Shuffle") }
                    }
                }
                items(completedTracks, key = { it.uri }) { track ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { CompletedTrackRow(track, onPlay, false) }
                        IconButton({ deleting = track }, Modifier.semantics { contentDescription = "Delete download: " + track.title }) { Glyph(Symbol.Close, Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(download: DownloadState, onCancel: (String) -> Unit, onRetry: (String) -> Unit) {
    val reduced = LocalReducedEffects.current
    val stage = download.stage
    val percent = when (val s = stage) {
        is DownloadStage.Downloading -> s.percent
        DownloadStage.Remuxing -> 100
        DownloadStage.Completed -> 100
        else -> 0
    }
    val isIndeterminate = stage is DownloadStage.Downloading && stage.totalBytes <= 0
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
            coil.compose.AsyncImage(rememberLibraryArtwork(download.artworkUri, CoverSize.Row), null,
                Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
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
