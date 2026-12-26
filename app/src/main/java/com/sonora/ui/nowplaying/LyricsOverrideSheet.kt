package com.sonora.ui.nowplaying

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.*
import com.sonora.ui.time
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** Explicit selection is never subject to automatic duration or artist gates. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricsOverrideSheet(
    track: Track, initialTitle: String, pinned: Boolean,
    onDismiss: () -> Unit, onProviders: () -> Unit,
    onReplace: suspend (String?, String?) -> Unit,
) {
    val resources = LocalResources.current
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(initialTitle) }
    var artist by remember { mutableStateOf(track.artist) }
    var results by remember { mutableStateOf(emptyList<ManualLyricCandidate>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun runAction(failure: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try { block() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { message = failure }
            finally { busy = false }
        }
    }
    fun replace(raw: String?, source: String?) = runAction(resources.getString(R.string.save_lyrics)) { onReplace(raw, source) }
    val pickLrc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runAction(resources.getString(R.string.lrc_help)) {
            val raw = withContext(Dispatchers.IO) {
                requireNotNull(resolver.openInputStream(uri)).use(LrcParser::readFile).also {
                    require(LrcParser.parse(it).any { line -> line.timeMs >= 0 && line.text.isNotBlank() })
                }
            }
            onReplace(raw, "local:lrc")
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color(0xFF17171C), contentColor = Color.White,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().imePadding().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("Search manually", style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.manual_lyrics), style = MaterialTheme.typography.bodySmall)
            }
            item { OutlinedTextField(title, { title = it.take(256); results = emptyList() }, Modifier.fillMaxWidth(),
                singleLine = true, enabled = !busy, label = { Text("Title") }) }
            item { OutlinedTextField(artist, { artist = it.take(256); results = emptyList() }, Modifier.fillMaxWidth(),
                singleLine = true, enabled = !busy, label = { Text(stringResource(R.string.optional_artist)) }) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        runAction(resources.getString(R.string.lrclib_failed)) {
                            results = withContext(Dispatchers.IO) { searchManualLyrics(title.trim(), artist.trim()) }
                            if (results.isEmpty()) message = resources.getString(R.string.try_title)
                        }
                    }, enabled = !busy && title.isNotBlank()) { Text("Search") }
                    TextButton(onClick = { pickLrc.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Import .lrc") }
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
                message?.let { Text(it, color = Color(0xFFFFD396)) }
            }
            items(results, contentType = { "lyrics" }) { hit ->
                val diff = abs(hit.durationMs - track.durationMs)
                Column(Modifier.fillMaxWidth().background(Color.White.copy(.06f), RoundedCornerShape(14.dp))
                    .clickable(enabled = !busy) { replace(hit.raw, "manual:lrclib:" + hit.id) }.padding(14.dp)) {
                    Text(hit.title, style = MaterialTheme.typography.titleMedium)
                    Text(listOf(hit.artist, hit.album).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (hit.durationMs > 0) Text(time(hit.durationMs), style = MaterialTheme.typography.labelSmall)
                    if (track.durationMs > 0 && hit.durationMs > 0 && diff > 8000L) {
                        Text(stringResource(R.string.duration_diff, time(diff)), color = Color(0xFFFFD396),
                            modifier = Modifier.background(Color(0x33FFAE42), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                    }
                }
            }
            item {
                TextButton(onClick = { if (pinned) replace(null, null) else onProviders() }, enabled = !busy) {
                    Text(if (pinned) stringResource(R.string.automatic_match) else stringResource(R.string.choose_provider))
                }
                TextButton(onClick = { replace(null, "none") }, enabled = !busy) { Text(stringResource(R.string.disable_lyrics)) }
            }
        }
    }
}
