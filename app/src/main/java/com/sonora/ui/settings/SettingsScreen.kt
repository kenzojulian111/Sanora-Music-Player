package com.sonora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.sonora.BuildConfig
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.OutputBackend
import com.sonora.player.LibraryState
import com.sonora.player.SonoraSettings
import com.sonora.player.OfflineShuffleMode
import com.sonora.ui.*
import com.sonora.ui.library.albumKey
import com.sonora.ui.nowplaying.SignalPathSheet
import com.sonora.ui.theme.SonoraAnimationSpeeds
import com.sonora.ui.theme.sonoraAnimationSpeedLabel
import com.sonora.ui.theme.SonoraRenderQualityMonitor
import com.sonora.ui.nowplaying.outputName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    library: LibraryState,
    signal: AudioSignalPathDiagnostics,
    backend: OutputBackend,
    settings: SonoraSettings,
    backupStatus: String,
    onBack: () -> Unit,
    onSettings: (SonoraSettings) -> Unit,
    onBackend: (OutputBackend) -> Unit,
    onRefresh: () -> Unit,
    onFullRescan: () -> Unit,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    profileName: String, profileAvatar: String?, onProfile: () -> Unit, onWrapped: () -> Unit,
    bitrate: Long?,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var artworkBytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(context) { artworkBytes = withContext(Dispatchers.IO) { ArtworkLoader.cacheSizeBytes(context) } }
    var studio by remember { mutableStateOf(false) }
    if(studio) com.sonora.ui.nowplaying.SquigEqualizerSheet(signal) { studio=false }
    var signalSheet by remember { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<String?>(null) }
    var section by remember { mutableStateOf<String?>(null) }
    var downloadTree by remember { mutableStateOf(context.getSharedPreferences("sonora_downloads", android.content.Context.MODE_PRIVATE).getString("tree_uri", null)) }
    val chooseDownloadTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            context.getSharedPreferences("sonora_downloads", android.content.Context.MODE_PRIVATE).edit().putString("tree_uri", uri.toString()).apply()
            downloadTree = uri.toString()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 22.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassSurface { SymbolButton(Symbol.Back, "Back", { if (section != null) section = null else onBack() }) }
            Text(when (section) {
                "profile" -> "Profile & REPLAY'26"; "services" -> "Connected Services"
                "engine" -> "Audio Engine"; "library" -> "Library & Storage"
                "appearance" -> "Appearance & Lockscreen"; else -> "Settings"
            }, Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            FormatBadge("v" + BuildConfig.VERSION_NAME)
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = LocalDockClearance.current),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (section == null) item {
                GlassSurface(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val menu = listOf(
                            "profile" to ("Profile & REPLAY'26" to "Identity and your year in listening"),
                            "services" to ("Connected Services" to "Sign-ins and music addons"),
                            "engine" to ("Audio Engine" to "Native backend, EQ and signal path"),
                            "library" to ("Library & Storage" to "Folders, scans, cache and backups"),
                            "appearance" to ("Appearance & Lockscreen" to "Effects, motion and the lockscreen player"),
                        )
                        menu.forEachIndexed { i, (key, texts) ->
                            Row(Modifier.fillMaxWidth().clickable { section = key }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(texts.first, style = MaterialTheme.typography.titleSmall)
                                    Text(texts.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Glyph(Symbol.Chevron, Modifier.size(18.dp))
                            }
                            if (i < menu.lastIndex) HorizontalDivider(color = Color.White.copy(alpha = .08f))
                        }
                    }
                }
            }
            if (section == "profile") item {
                SettingsGroup("PROFILE & REPLAY'26", "Your listening identity stays on this device.") {
                    Row(Modifier.fillMaxWidth().clickable(onClick = onProfile).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ProfileAvatar(profileAvatar, Modifier.size(44.dp))
                        Column(Modifier.weight(1f)) {
                            Text(profileName.ifBlank { "Local Listener" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Edit local profile", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Glyph(Symbol.Edit, Modifier.size(19.dp))
                    }
                    TextButton(onWrapped, Modifier.fillMaxWidth()) { Text("View my REPLAY'26"); Glyph(Symbol.Chevron, Modifier.size(16.dp)) }
                }
            }
            if (section == "services") item {
                SettingsGroup("CONNECTED SERVICES", "Sign in and start playback in your music app. Return here to control its Android media session.") {
                    ConnectedServices(settings.playerTheme)
                }
            }
            if (section == "services") item {
                SettingsGroup("MUSIC ADDONS", "Addon servers for FLAC and AAC from more catalogues, played in SONORA's engine.") {
                    AddonSettings()
                }
            }
            if (section == "engine") item {
                SettingsGroup("AUDIO QUALITY & ENGINE", "Choose how SONORA opens local FLAC files.") {
                    Text("Preferred native backend", style = MaterialTheme.typography.titleSmall)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(OutputBackend.Auto to "Auto", OutputBackend.AAudio to "AAudio (Oboe)", OutputBackend.DirectPcm to "Direct PCM").forEachIndexed { index, (value, label) ->
                                SegmentedButton(backend == value, { onBackend(value) }, SegmentedButtonDefaults.itemShape(index, 3)) {
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Text(when (backend) {
                        OutputBackend.Auto -> "Automatically selects the best backend for your track and output device."
                        OutputBackend.AAudio -> "Balanced compatibility for speakers, Bluetooth, and 48 kHz streams."
                        OutputBackend.DirectPcm -> "Low-latency direct hardware path when supported by your device or DAC."
                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ studio=true }) { Text("AutoEQ Studio") }
                    SettingToggle("Engine routing mode", if (settings.forceMedia3Fallback) "Force Media3 fallback for diagnostic comparison" else "Auto: native FLAC with Media3 fallback", settings.forceMedia3Fallback) {
                        onSettings(settings.copy(forceMedia3Fallback = it))
                    }
                    Column(Modifier.fillMaxWidth().clickable { signalSheet = true }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Device audio capabilities", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${signal.platformRoute.reportedHardwareRate?.takeIf { it > 0 }?.let { "${it} Hz" } ?: "HAL rate not reported"} · ${signal.clientStream.sharingMode ?: "sharing mode not reported"} · ${signal.outputName()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("Tap for verified signal path diagnostics", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (section == "library") item {
                SettingsGroup("DOWNLOADS", "Download YouTube Music audio as the original compressed stream.") {
                    Text("Storage location", style = MaterialTheme.typography.titleSmall)
                    Text(downloadTree?.let { "SD card · ${androidx.documentfile.provider.DocumentFile.fromTreeUri(context, android.net.Uri.parse(it))?.name ?: "Selected folder"}" }
                        ?: "Internal storage · Music/SONORA", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ chooseDownloadTree.launch(downloadTree?.let(android.net.Uri::parse)) }, Modifier.fillMaxWidth()) {
                        Glyph(Symbol.Folder, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if (downloadTree == null) "Choose SD card folder" else "Change SD card folder")
                    }
                    if (downloadTree != null) TextButton({
                        runCatching { context.contentResolver.releasePersistableUriPermission(android.net.Uri.parse(downloadTree!!), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                        context.getSharedPreferences("sonora_downloads", android.content.Context.MODE_PRIVATE).edit().remove("tree_uri").apply()
                        downloadTree = null
                    }) { Text("Use internal storage") }
                    Text("Original OPUS/AAC stream is saved without re-encoding.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (section == "library") item {
                SettingsGroup("PLAYBACK & LIBRARY", "Local controls for playback and library scans.") {
                    Text("Offline Shuffle Mode", style = MaterialTheme.typography.titleSmall)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(OfflineShuffleMode.RANDOM to "Random", OfflineShuffleMode.BY_GENRE to "By Genre").forEachIndexed { index, (mode, label) ->
                            SegmentedButton(settings.offlineShuffleMode == mode, { onSettings(settings.copy(offlineShuffleMode = mode)) }, SegmentedButtonDefaults.itemShape(index, 2)) {
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Text(if (settings.offlineShuffleMode == OfflineShuffleMode.BY_GENRE)
                        "Groups local tracks by genre, then shuffles genres and tracks while keeping the current track first. Missing tags fall back to artist or album."
                    else "Shuffles upcoming local tracks in a random order.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider(color = Color.White.copy(alpha = .08f))
                    SettingToggle("Gapless track pre-open", "Prepare the next compatible native stream before the current track ends", settings.gaplessPreopen) {
                        onSettings(settings.copy(gaplessPreopen = it))
                    }
                    SettingToggle("Pause when headphones disconnect", "Pause when headphones or output disconnect", settings.pauseOnHeadsetDisconnect) {
                        onSettings(settings.copy(pauseOnHeadsetDisconnect = it))
                    }
                    SettingToggle("Show ReplayGain tag info", "Show embedded track and album gain values in Now Playing", settings.showReplayGainInfo) {
                        onSettings(settings.copy(showReplayGainInfo = it))
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = .08f))
                    Text("Local Music · Saved Folders", style = MaterialTheme.typography.titleSmall)
                    Text("${library.folders.size} saved folders · ${library.tracks.size} tracks in this library", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onAddFolder, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                        Glyph(Symbol.Plus, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Add Folder")
                    }
                    library.folders.forEach { folder ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Glyph(Symbol.Folder, Modifier.size(20.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(folder.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${library.tracks.count { it.folder == folder.uri }} local tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton({ removeTarget = folder.uri }) { Text("Remove") }
                        }
                    }
                    if (library.loading) {
                        Text(library.scanMessage.ifBlank { "Scanning local music…" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onRefresh, Modifier.weight(1f), enabled = !library.loading, shape = RoundedCornerShape(16.dp)) { Text("Rescan") }
                        OutlinedButton(onFullRescan, Modifier.weight(1f), enabled = !library.loading, shape = RoundedCornerShape(16.dp)) { Text("Full rescan") }
                    }
                }
            }
            if (section == "appearance") item {
                SettingsGroup("APPEARANCE", "Tune the full-screen player details.") {
                    if (android.os.Build.VERSION.SDK_INT >= 31) SettingToggle("Reduced effects", "Use solid surfaces and disable refraction, artwork washes and lyric blur", settings.reducedEffects) {
                        onSettings(settings.copy(reducedEffects = it))
                    }
                    Text("Rendering profile", style = MaterialTheme.typography.titleSmall)
                    Text("Performance uses flat surfaces without refraction or blur. Reduced effects above always wins.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("Ultra", "Balanced", "Performance").forEachIndexed { index, label ->
                            SegmentedButton(selected = settings.renderProfile == label, onClick = { onSettings(settings.copy(renderProfile = label)) }, shape = SegmentedButtonDefaults.itemShape(index, 3)) {
                                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    val frames = SonoraRenderQualityMonitor.snapshot
                    if (frames.samples > 0) Text(
                        "Recent frame times · UI p95 ${"%.1f".format(java.util.Locale.ROOT, frames.uiP95Ms)} ms · GPU p95 ${if (frames.gpuP95Ms > 0f) "${"%.1f".format(java.util.Locale.ROOT, frames.gpuP95Ms)} ms" else "not reported"} · ${frames.missedFrames} misses / ${frames.samples} frames",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingToggle("Artwork ambience", "Tint the background wash from cover art; active controls stay SONORA gold", settings.dynamicArtworkTint) {
                        onSettings(settings.copy(dynamicArtworkTint = it))
                    }
                    SettingToggle("Pure AMOLED canvas", "Use true black backgrounds and turn off ambient artwork bloom", settings.pureAmoled) {
                        onSettings(settings.copy(pureAmoled = it))
                    }
                    SettingToggle("Technical format badge", "Show source format, bit depth, sample rate, and channel count", settings.showTechnicalSpecs) {
                        onSettings(settings.copy(showTechnicalSpecs = it))
                    }
                    SettingToggle("Vinyl style on lockscreen", "Render the playing cover as a Picture Disc Vinyl on the lockscreen and system media controls", settings.vinylLockscreen) {
                        onSettings(settings.copy(vinylLockscreen = it))
                    }
                    Text("Animation speed", style = MaterialTheme.typography.titleSmall)
                    Text("Scales every animation in SONORA. The system animator scale is followed automatically.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SonoraAnimationSpeeds.forEachIndexed { index, speed ->
                            SegmentedButton(
                                selected = settings.animationSpeed == speed,
                                onClick = { onSettings(settings.copy(animationSpeed = speed)) },
                                shape = SegmentedButtonDefaults.itemShape(index, SonoraAnimationSpeeds.size),
                            ) {
                                Text(sonoraAnimationSpeedLabel(speed), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = .08f))
                    OutlinedButton({
                        context.startActivity(
                            android.content.Intent(context, com.sonora.ui.lockscreen.LockscreenActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Open lockscreen") }
                    Text("A full-screen player over the system lockscreen, tinted by the playing artwork. Add the SONORA Lockscreen tile to Quick Settings to open it while the phone is locked.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    var wake by remember { mutableStateOf(com.sonora.ui.lockscreen.LockscreenSettings.wakeEnabled(context)) }
                    var overlays by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
                    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
                    DisposableEffect(lifecycle) {
                        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                overlays = android.provider.Settings.canDrawOverlays(context)
                            }
                        }
                        lifecycle.addObserver(observer)
                        onDispose { lifecycle.removeObserver(observer) }
                    }
                    SettingToggle(
                        "Show when the screen wakes",
                        "Open this player after the phone screen turns on while it is locked",
                        wake,
                    ) { checked ->
                        wake = checked
                        com.sonora.ui.lockscreen.LockscreenSettings.setWakeEnabled(context, checked)
                        if (checked && !android.provider.Settings.canDrawOverlays(context)) {
                            context.startActivity(
                                android.content.Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:${context.packageName}"),
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }
                    if (wake && !overlays) Text(
                        "Allow \"display over other apps\" (and on MIUI also \"display pop-up windows while running in the background\") so the lockscreen can open while the phone is locked.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (section == "library") item {
                SettingsGroup("STORAGE & BACKUP", "Backups contain local playlists and listening history. Audio files stay where they are.") {
                    SettingSummary("Artwork cache", "${formatBytes(artworkBytes)} on-device cover cache")
                    SettingSummary("Local library index", "${library.tracks.size} tracks · ${library.tracks.distinctBy(::albumKey).size} albums · ${library.playlists.size} playlists")
                    OutlinedButton({
                        scope.launch(Dispatchers.IO) {
                            ArtworkLoader.clearCache(context)
                            val size = ArtworkLoader.cacheSizeBytes(context)
                            withContext(Dispatchers.Main) { artworkBytes = size }
                        }
                    }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("Clear Artwork Cache") }
                    HorizontalDivider(color = Color.White.copy(alpha = .08f))
                    Text("Backup and Restore", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onExportBackup, Modifier.weight(1f), shape = RoundedCornerShape(16.dp)) { Text("Export JSON") }
                        OutlinedButton(onImportBackup, Modifier.weight(1f), shape = RoundedCornerShape(16.dp)) { Text("Import JSON") }
                    }
                    if (backupStatus.isNotBlank()) Text(backupStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (section == null) item {
                Text(
                    "SONORA v${BuildConfig.VERSION_NAME} · Native libFLAC 1.5.0 + Oboe 1.11.2 · Local-First Lossless Engine",
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }

    if (signalSheet) SignalPathSheet(signal, backend, onBackend, bitrate) { signalSheet = false }
    removeTarget?.let { uri ->
        val folder = library.folders.firstOrNull { it.uri == uri }?.name ?: "folder"
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove $folder?") },
            text = { Text("This removes the saved folder and its entries from SONORA. The audio files remain on your device.") },
            confirmButton = { TextButton({ onRemoveFolder(uri); removeTarget = null }) { Text("Remove") } },
            dismissButton = { TextButton({ removeTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SettingsGroup(title: String, detail: String, content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)) {
        Column(Modifier.fillMaxWidth().padding(17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
private fun SettingToggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun SettingSummary(title: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024f * 1024f))
}
