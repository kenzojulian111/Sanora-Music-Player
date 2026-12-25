package com.sonora.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadStorageCard(folders: List<ScannedFolderEntity>, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val storage = remember(context) { DownloadStorage(context) }
    val changes = remember(storage) { storage.changes }
    val tree by changes.collectAsStateWithLifecycle(storage.tree)
    val scope = rememberCoroutineScope()
    var chooser by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val free by produceState<Long?>(null, tree) {
        value = withContext(Dispatchers.IO) { storage.freeBytes(tree) }
    }
    val label by produceState("Selected folder", tree) {
        value = withContext(Dispatchers.IO) { storage.label(tree) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            busy = true; error = null
            try {
                note = withContext(Dispatchers.IO) {
                    storage.select(uri)
                    if (storage.overlaps(uri.toString(), folders))
                        "This overlaps a local music folder. A dedicated subfolder keeps downloads tidy; existing songs are never counted as downloads."
                    else null
                }
                chooser = false
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: SecurityException) { error = "Folder permission was denied. Choose a writable folder; your previous location is unchanged." }
            catch (e: Exception) { error = (e.message ?: "Cannot use this folder.") + " Your previous location is unchanged." }
            finally { busy = false }
        }
    }
    val gold = Color(0xFFE3C57E)
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(Color(0xFF08080B))
        .border(.75.dp, Brush.verticalGradient(listOf(Color.White.copy(.22f), Color.White.copy(.06f))), shape)
        .clickable(enabled = !busy) { chooser = true }.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Storage location", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = gold)
            TextButton({ chooser = true }, enabled = !busy) { Text("Change", color = gold) }
        }
        Text(if (tree == null) "Internal storage" else "SD card / Custom folder", color = Color.White)
        Text(label, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.7f))
        free?.let { Text(android.text.format.Formatter.formatFileSize(context, it) + " available", style = MaterialTheme.typography.bodySmall) }
        Text("Applies to new downloads. Existing songs stay in their current folder.", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.6f))
        note?.let { Text(it, color = gold, style = MaterialTheme.typography.bodySmall) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = gold)
    }
    if (chooser) ModalBottomSheet(onDismissRequest = { if (!busy) chooser = false }, containerColor = Color(0xFF08080B)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Download storage", style = MaterialTheme.typography.titleLarge, color = gold)
            TextButton({ storage.useInternal(); error = null; note = null; chooser = false }, enabled = !busy) {
                Text("Internal storage (Default) — Music/SONORA/Downloads", color = Color.White)
            }
            TextButton({ picker.launch(tree?.let(android.net.Uri::parse)) }, enabled = !busy) {
                Text("SD Card / Choose custom folder", color = gold)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (busy) Text("Checking folder access…", color = gold)
        }
    }
}
