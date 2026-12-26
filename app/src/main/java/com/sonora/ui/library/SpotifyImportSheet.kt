package com.sonora.ui.library

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.*
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import kotlinx.coroutines.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpotifyImportSheet(dismiss: () -> Unit, saved: (String) -> Unit) {
    val resources = LocalResources.current
    val context = LocalContext.current.applicationContext
    val importer = remember(context) { SpotifyPlaylistImport(context) }
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<SpotifyPublicPlaylistParser.Preview?>(null) }
    var matches by remember { mutableStateOf<List<SpotifyTrackMatch>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var progress by remember { mutableIntStateOf(0) }
    var phase by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var ready by remember { mutableStateOf(false) }
    val gold = Color(0xFFE3C57E)
    fun cancel() { job?.cancel(); job = null; phase = null; ready = false; matches = emptyList(); selected = emptySet() }
    ModalBottomSheet(onDismissRequest = { job?.cancel(); dismiss() }, containerColor = Color(0xFF08080B),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.9f).imePadding().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Import from Spotify link", style = MaterialTheme.typography.titleLarge, color = gold)
            Text(stringResource(R.string.spotify_help), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.7f))
            if (!ready) OutlinedTextField(url, { url = it; error = null }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.spotify_hint)) }, enabled = phase == null, singleLine = true, isError = error != null)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            preview?.notice?.let { Text(it, color = gold, style = MaterialTheme.typography.bodySmall) }
            if (phase != null) {
                Text(phase!!, color = gold)
                if (preview == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = gold)
                else LinearProgressIndicator(progress = { progress.toFloat() / preview!!.tracks.size.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(), color = gold)
                if (!ready) TextButton({ cancel() }) { Text(stringResource(R.string.cancel), color = gold) }
            }
            if (ready) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.playlist_name)) }, enabled = phase == null)
                val local = matches.count { it.track != null && it.local }
                val ytm = matches.count { it.track != null && !it.local }
                Text("${local + ytm} matched ($local local · $ytm YTM) · ${matches.size - local - ytm} not found", style = MaterialTheme.typography.bodyMedium)
                if (matches.any { it.unavailable }) Text(stringResource(R.string.spotify_retry), color = gold, style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(matches) { index, match ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(index in selected, { checked -> selected = if (checked) selected + index else selected - index },
                                enabled = match.track != null && phase == null)
                            Column(Modifier.weight(1f)) {
                                Text(match.metadata.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(match.metadata.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                match.track?.let { track -> Text("→ " + track.title + " · " + track.artist,
                                    style = MaterialTheme.typography.labelSmall, color = Color.White.copy(.6f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                            }
                            Surface(shape = RoundedCornerShape(6.dp), color = if (match.track == null) Color.White.copy(.06f) else gold.copy(.12f)) {
                                Text(if (match.track == null) "Not found" else if (match.local) "Local" else "YTM",
                                    Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                    color = if (match.track == null) Color.White.copy(.6f) else gold, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton({ ready = false; matches = emptyList(); selected = emptySet() }, enabled = phase == null) { Text(stringResource(R.string.another_link)) }
                    Button({
                        phase = resources.getString(R.string.saving_playlist); error = null
                        job = scope.launch {
                            try {
                                val id = withContext(Dispatchers.IO) { importer.save(name, preview?.playlist?.coverUrl, matches.filterIndexed { i, _ -> i in selected }) }
                                saved(id)
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (e: Exception) { error = resources.getString(R.string.playlist_failed) }
                            finally { phase = null; job = null }
                        }
                    }, enabled = selected.isNotEmpty() && name.isNotBlank() && phase == null) { Text("Save (${selected.size})") }
                }
            } else if (phase == null) {
                Button({
                    val validation = runCatching { SpotifyPublicPlaylistParser.normalize(url) }
                    if (validation.isFailure) { error = resources.getString(R.string.spotify_hint); return@Button }
                    error = null; phase = resources.getString(R.string.reading_playlist); preview = null; progress = 0; matches = emptyList()
                    job = scope.launch {
                        try {
                            val loaded = withContext(Dispatchers.IO) { SpotifyPublicPlaylistParser.fetchPreview(url) }
                            preview = loaded; name = loaded.playlist.title
                            phase = "Matching 0 / ${loaded.tracks.size}…"
                            val result = importer.match(loaded.tracks) { done, _ ->
                                withContext(Dispatchers.Main.immediate) {
                                    progress = done; phase = "Matching $done / ${loaded.tracks.size}…"
                                }
                            }
                            matches = result; selected = result.indices.filter { result[it].track != null }.toSet(); ready = true
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (e: Exception) { error = resources.getString(R.string.playlist_error) }
                        finally { phase = null; job = null }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.preview_matches)) }
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistActionSheet(signedIn: Boolean, dismiss: () -> Unit, create: () -> Unit, importSpotify: () -> Unit, refresh: () -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = Color(0xFF08080B)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Make it yours", style = MaterialTheme.typography.titleLarge, color = Color(0xFFE3C57E))
            PlaylistAction(Symbol.Plus, "Create new playlist", stringResource(R.string.local_playlist)) { dismiss(); create() }
            PlaylistAction(Symbol.Library, "Import from Spotify link", stringResource(R.string.preview_help)) { dismiss(); importSpotify() }
            if (signedIn) PlaylistAction(Symbol.Refresh, "Refresh YTM playlists", stringResource(R.string.refresh_account)) { dismiss(); refresh() }
        }
    }
}

@Composable
private fun PlaylistAction(symbol: Symbol, title: String, detail: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().clip(shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(.07f), Color.White.copy(.025f))))
        .border(.75.dp, Brush.verticalGradient(listOf(Color.White.copy(.22f), Color.White.copy(.07f))), shape)
        .clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CompositionLocalProvider(LocalContentColor provides Color(0xFFE3C57E)) { Glyph(symbol, Modifier.size(24.dp)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color.White, style = MaterialTheme.typography.titleSmall)
            Text(detail, color = Color.White.copy(.6f), style = MaterialTheme.typography.bodySmall)
        }
    }
}
