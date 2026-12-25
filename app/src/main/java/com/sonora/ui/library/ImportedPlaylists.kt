package com.sonora.ui.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SourcePill(source: String) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = CircleShape, color = when (source) {
        "LOCAL" -> colors.primaryContainer
        "QOBUZ" -> colors.secondaryContainer
        "YTM" -> colors.tertiaryContainer
        else -> colors.surfaceVariant
    }) {
        Text(source, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun ImportedPlaylists(
    query: String = "", songs: Boolean = true, playlists: Boolean = true, initialPlaylistId: String? = null, onPlay: (Track) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val dao = remember(context) { LibraryDatabase.get(context).imports() }
    val importer = remember(context) { PlaylistImports(context) }
    val saved by remember(dao) { dao.observePlaylists() }.collectAsStateWithLifecycle(emptyList())
    var selected by rememberSaveable { mutableStateOf<String?>(initialPlaylistId) }
    var importing by rememberSaveable { mutableStateOf(false) }
    val current = saved.find { it.playlistId == selected } ?: saved.firstOrNull()
    val searching = query.isNotBlank()
    val ids = if (searching && songs) saved.map { it.playlistId } else listOfNotNull(current?.playlistId)
    val rows by key(ids) {
        remember(dao, ids) {
            if (ids.isEmpty()) flowOf(emptyList<ImportedPlaylistTrackEntity>())
            else combine(ids.map { dao.observeTracks(it) }) { lists -> lists.flatMap { it } }
        }.collectAsStateWithLifecycle(emptyList())
    }
    val matches = remember(rows, query, songs) {
        if (!songs) emptyList() else if (!searching) rows else rows.filter {
            it.title.contains(query, true) || it.artist.contains(query, true) || it.album.orEmpty().contains(query, true)
        }
    }
    val choices = saved.filter { playlists && it.title.contains(query, true) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<Long?>(null) }
    var failed by remember { mutableStateOf<Long?>(null) }
    fun play(row: ImportedPlaylistTrackEntity) {
        if (busy != null) return
        busy = row.id
        failed = null
        scope.launch {
            try {
                val track = withContext(Dispatchers.IO) { importer.resolve(row) }
                if (track != null) onPlay(track) else failed = row.id
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = row.id
            } finally {
                busy = null
            }
        }
    }
    @Composable fun trackRow(row: ImportedPlaylistTrackEntity) {
        val origin = when (row.resolvedOrigin?.substringBefore('_')) {
            "LOCAL" -> "LOCAL"
            "QOBUZ" -> "QOBUZ"
            "YTM", "YOUTUBE" -> "YTM"
            "ADDON" -> "ADDON"
            else -> "NO_SOURCE"
        }
        val retry = origin == "NO_SOURCE" || failed == row.id
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).alpha(if (retry) .55f else 1f)) {
                Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(row.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            SourcePill(if (failed == row.id) "NO_SOURCE" else origin)
            TextButton({ play(row) }, enabled = busy == null) {
                Text(if (busy == row.id) "Finding…" else if (retry) "Retry" else "Play")
            }
        }
    }
    if (!searching || choices.isNotEmpty() || matches.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = if (searching) 0.dp else 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Imported playlists", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (!searching) TextButton({ importing = true }) { Text("Import Spotify") }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(choices, key = { it.playlistId }) { playlist ->
                    FilterChip(!searching && playlist == current, {
                        selected = playlist.playlistId
                        expanded = true
                    }, { Text(playlist.title, maxLines = 1) })
                }
            }
            matches.take(3).forEach { trackRow(it) }
            if (matches.size > 3) TextButton({ if (searching) selected = null; expanded = true }) { Text("View all (${matches.size})") }
        }
    }
    if (expanded) {
        val results = searching && selected == null
        val detail = if (results) matches else rows.filter { it.playlistId == current?.playlistId }
        AlertDialog(onDismissRequest = { expanded = false }, title = { Text(if (results) "Imported songs" else current?.title.orEmpty()) },
            text = { LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(detail, key = { it.id }) { trackRow(it) }
            } }, confirmButton = { TextButton({ expanded = false }) { Text("Done") } })
    }
    if (importing) SpotifyImportSheet({ importing = false }) {
        importing = false
        android.widget.Toast.makeText(context, "Playlist saved in Made by you", android.widget.Toast.LENGTH_SHORT).show()
    }
}
