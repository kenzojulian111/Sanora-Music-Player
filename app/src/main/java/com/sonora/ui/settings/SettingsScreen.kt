package com.sonora.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.BuildConfig
import com.sonora.R
import androidx.compose.ui.res.stringResource
import com.sonora.audio.HardwareAudioProfiler
import com.sonora.audio.HardwareDeviceClass
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.OutputBackend
import com.sonora.playback.PlaybackRuntime
import com.sonora.playback.openBackend
import com.sonora.player.LibraryState
import com.sonora.player.OfflineShuffleMode
import com.sonora.player.PlayerTheme
import com.sonora.player.SonoraSettings
import com.sonora.ui.*
import com.sonora.ui.library.albumKey
import com.sonora.ui.nowplaying.*
import com.sonora.ui.theme.SonoraAnimationSpeeds
import com.sonora.ui.theme.SonoraRenderQualityMonitor
import com.sonora.ui.theme.sonoraAnimationSpeedLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val REPOSITORY = "https://github.com/kenzojulian111/Sanora-Music-Player"
private val panel = Color(0xFF19191D)
private val muted = Color(0xFFB9BAC2)
private val hairline = Color.White.copy(.085f)
private val groupShape = RoundedCornerShape(22.dp)

@Composable
fun SettingsScreen(
    library: LibraryState,
    signal: AudioSignalPathDiagnostics,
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
    profileHandle: String? = null,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var section by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var modal by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var removeTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val rootScroll = rememberLazyListState()
    val screen = section
    fun back() {
        when {
            section != null -> section = null
            query.isNotEmpty() -> { query = ""; focus.clearFocus() }
            else -> onBack()
        }
    }
    BackHandler(screen != null || query.isNotEmpty()) { back() }
    fun open(page: SettingsPage) {
        focus.clearFocus()
        when (page) {
            SettingsPage.Replay -> onWrapped()
            SettingsPage.GitHub -> context.launchPage(Intent(Intent.ACTION_VIEW, Uri.parse(REPOSITORY)))
            SettingsPage.Pipeline, SettingsPage.Eq -> modal = page
            SettingsPage.BitPerfect -> Unit // The inline switch owns this row.
            else -> section = page
        }
    }
    // One monochrome accent also applies to the switches in nested modal sheets.
    val scheme = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = remember(scheme) {
        scheme.copy(primary = Color.White, onPrimary = Color.Black, secondaryContainer = Color.White,
            onSecondaryContainer = Color.Black, onSurfaceVariant = muted)
    }) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 20.dp, top = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.background(panel, CircleShape).border(1.dp, hairline, CircleShape)) {
                    SymbolButton(Symbol.Back, "Back", ::back)
                }
                Text(if (screen == SettingsPage.Updates) stringResource(R.string.upd_title) else screen?.title ?: "Settings", Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                    style = if (screen == null) MaterialTheme.typography.headlineLarge else
                        MaterialTheme.typography.headlineSmall.copy(fontSize = if (screen == SettingsPage.Services) 23.sp else MaterialTheme.typography.headlineSmall.fontSize),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (screen == null || screen == SettingsPage.Services) BadgeText("v" + BuildConfig.VERSION_NAME)
            }
            if (screen == null) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
                    placeholder = { Text("Search settings") }, singleLine = true, shape = RoundedCornerShape(18.dp),
                    leadingIcon = { Glyph(Symbol.Search, Modifier.size(20.dp)) },
                    trailingIcon = { if (query.isNotEmpty()) SymbolButton(Symbol.Close, "Clear search", { query = "" }) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = panel, focusedContainerColor = panel,
                        unfocusedBorderColor = hairline, focusedBorderColor = Color.White.copy(.4f)))
                LaunchedEffect(query) { if (query.isNotEmpty()) rootScroll.scrollToItem(0) }
                val identity = profileHandle?.takeIf { it.isNotBlank() } ?: profileName
                val groups = remember(query, identity) { searchSettings(query, identity).groupBy { it.group } }
                LazyColumn(Modifier.fillMaxSize(), state = rootScroll,
                    contentPadding = PaddingValues(18.dp, 8.dp, 18.dp, LocalDockClearance.current + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (groups.isEmpty()) item {
                        Text("No matching settings", Modifier.fillMaxWidth().padding(24.dp), color = muted, textAlign = TextAlign.Center)
                    }
                    groups.forEach { (group, pages) ->
                        item(key = group.name, contentType = "group") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (group.title.isNotBlank()) Header(group.title)
                                Column(Modifier.fillMaxWidth().clip(groupShape).background(panel).border(1.dp, hairline, groupShape)) {
                                    pages.forEachIndexed { index, page ->
                                        if (index != 0) HorizontalDivider(Modifier.padding(start = 61.dp), color = hairline)
                                        SettingsRow(page, signal, identity, profileAvatar) { open(page) }
                                    }
                                }
                            }
                        }
                    }
                    if (query.isBlank()) item {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("SONORA v" + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.labelLarge)
                            Text(signal.transportLabel(), style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                }
            } else key(screen) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp, 10.dp, 18.dp, LocalDockClearance.current + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    when (screen) {
                        SettingsPage.Updates -> item { com.sonora.ui.update.UpdateSettings() }
                        SettingsPage.Services -> item {
                            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                ConnectedServices(profileName, profileAvatar, profileHandle, onProfile)
                                SettingsCard("MUSIC ADDONS", "Connect a compatible catalogue to search and stream music.") { AddonSettings() }
                            }
                        }
                        SettingsPage.Output -> item {
                            SettingsCard("NATIVE BACKEND", signal.outputName() + " · " + signal.transportLabel()) {
                                OutputBackendSelector(onBackend, showStatus = true)
                                SettingToggle("Force Media3 fallback", "Use Media3 for local playback comparisons.", settings.forceMedia3Fallback) {
                                    onSettings(settings.copy(forceMedia3Fallback = it))
                                }
                                OutlinedButton({ open(SettingsPage.Pipeline) }, Modifier.fillMaxWidth()) { Text("Audio Pipeline") }
                            }
                        }
                        SettingsPage.Playback -> item {
                            SettingsCard("OFFLINE SHUFFLE", "Choose the order for upcoming tracks.") {
                                SettingChoices(listOf("Random", "By genre"), OfflineShuffleMode.entries.indexOf(settings.offlineShuffleMode)) {
                                    onSettings(settings.copy(offlineShuffleMode = OfflineShuffleMode.entries[it]))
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
                            }
                        }
                        SettingsPage.Library -> item {
                            SettingsCard("SAVED FOLDERS", "Removing a folder keeps its audio files on the device.") {
                                val counts by produceState<Map<String, Int>>(emptyMap(), library.tracks) {
                                    value = withContext(Dispatchers.Default) { library.tracks.groupingBy { it.folder.orEmpty() }.eachCount() }
                                }
                                Text("${library.folders.size} saved folders · ${library.tracks.size} tracks in this library", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton(onAddFolder, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                                    Glyph(Symbol.Plus, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Add Folder")
                                }
                                library.folders.forEach { folder ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Glyph(Symbol.Folder, Modifier.size(20.dp))
                                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                            Text(folder.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${counts[folder.uri] ?: 0} local tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        SettingsPage.Storage -> {
                            item { SettingsCard("DOWNLOADS", "Save YouTube Music audio as the original OPUS or AAC stream.") {
                                com.sonora.ui.library.DownloadStorageCard(library.folders)
                            } }
                            item { ArtworkSettings(library) }
                        }
                        SettingsPage.Backup -> item {
                            SettingsCard("LOCAL BACKUP", "One JSON file includes settings, listening history, playlists, EQ profiles, manual lyrics and timing offsets. Audio files and service sign-ins stay on this device.") {
                                Button(onExportBackup, Modifier.fillMaxWidth()) { Text("Export data") }
                                OutlinedButton(onImportBackup, Modifier.fillMaxWidth()) { Text("Import data") }
                                Text("You’ll be asked before existing data is replaced.", style = MaterialTheme.typography.bodySmall, color = muted)
                                if (backupStatus.isNotBlank()) Text(backupStatus, style = MaterialTheme.typography.bodyMedium)
                                HorizontalDivider(color = hairline)
                                TextButton(onWrapped, Modifier.fillMaxWidth()) { Text("View Replay") }
                            }
                        }
                        SettingsPage.Appearance -> item {
                            SettingsCard("NOW PLAYING", "Choose the player layout used across your library.") {
                                SettingChoices(PlayerTheme.entries.map { it.name }, PlayerTheme.entries.indexOf(settings.playerTheme)) {
                                    onSettings(settings.copy(playerTheme = PlayerTheme.entries[it]))
                                }
                                SettingToggle("Artwork ambience", "Use cover colors behind the player.", settings.dynamicArtworkTint) {
                                    onSettings(settings.copy(dynamicArtworkTint = it))
                                }
                                SettingToggle("Pure AMOLED canvas", "Use true black backgrounds and turn off ambient artwork bloom", settings.pureAmoled) {
                                    onSettings(settings.copy(pureAmoled = it))
                                }
                                SettingToggle("Technical format badge", "Show source format, bit depth, sample rate, and channel count", settings.showTechnicalSpecs) {
                                    onSettings(settings.copy(showTechnicalSpecs = it))
                                }
                                Text("Animation speed", style = MaterialTheme.typography.titleSmall)
                                SettingChoices(SonoraAnimationSpeeds.map { sonoraAnimationSpeedLabel(it) }, SonoraAnimationSpeeds.indexOf(settings.animationSpeed)) {
                                    onSettings(settings.copy(animationSpeed = SonoraAnimationSpeeds[it]))
                                }
                            }
                        }
                        SettingsPage.Lockscreen -> item {
                            SettingsCard("PICTURE DISC", "Control the player shown while your phone is locked.") {
                                SettingToggle("Vinyl style on lockscreen", "Render the playing cover as a Picture Disc Vinyl on the lockscreen and system media controls", settings.vinylLockscreen) {
                                    onSettings(settings.copy(vinylLockscreen = it))
                                }
                                OutlinedButton({
                                    context.launchPage(
                                        android.content.Intent(context, com.sonora.ui.lockscreen.LockscreenActivity::class.java),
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
                                        context.launchPage(
                                            android.content.Intent(
                                                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                android.net.Uri.parse("package:${context.packageName}"),
                                            ),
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
                        SettingsPage.Performance -> {
                            item { SettingsCard("DISPLAY") { DisplayPreferenceControls() } }
                            item { SettingsCard("RENDERING", "Balanced adapts to the device. Performance simplifies glass and artwork effects.") {
                                val profiles = listOf("Ultra", "Balanced", "Performance")
                                SettingChoices(profiles, profiles.indexOf(settings.renderProfile)) { onSettings(settings.copy(renderProfile = profiles[it])) }
                                if (android.os.Build.VERSION.SDK_INT >= 31) SettingToggle("Reduced effects", "Use simpler surfaces and reduce motion.", settings.reducedEffects) {
                                    onSettings(settings.copy(reducedEffects = it))
                                }
                                val frames = SonoraRenderQualityMonitor.snapshot
                                if (frames.samples > 0) Text(
                                    "Recent frame times · UI p95 ${"%.1f".format(java.util.Locale.ROOT, frames.uiP95Ms)} ms · GPU p95 ${if (frames.gpuP95Ms > 0f) "${"%.1f".format(java.util.Locale.ROOT, frames.gpuP95Ms)} ms" else "not reported"} · ${frames.missedFrames} misses / ${frames.samples} frames",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } }
                        }
                        SettingsPage.Language -> item {
                            val locale = LocalConfiguration.current.locales[0]
                            SettingsCard("LANGUAGE", "SONORA’s interface is available in English. Android controls the regional format for dates and times.") {
                                SettingSummary("Device language", locale.displayName)
                                OutlinedButton({ context.launchPage(Intent(Settings.ACTION_LOCALE_SETTINGS)) }, Modifier.fillMaxWidth()) {
                                    Text("Android language settings")
                                }
                            }
                        }
                        SettingsPage.Licenses -> item {
                            SettingsCard("LICENSES & CREDITS") {
                                SettingSummary("SONORA", "GNU General Public License v3.0")
                                SettingSummary("libFLAC 1.5.0", "Josh Coalson & Xiph.Org Foundation · BSD 3-Clause")
                                SettingSummary("Oboe 1.11.2", "Google · Apache License 2.0")
                                SettingSummary("AutoEq", "Jaakko Pasanen · MIT License · Parametric EQ presets")
                                val license by produceState("") {
                                    value = withContext(Dispatchers.IO) { context.assets.open("licenses/autoeq.txt").bufferedReader().use { it.readText() } }
                                }
                                if (license.isNotBlank()) Text(license, style = MaterialTheme.typography.bodySmall, color = muted)
                                TextButton({ context.launchPage(Intent(Intent.ACTION_VIEW, Uri.parse(REPOSITORY + "/blob/HEAD/THIRD_PARTY_NOTICES.md"))) }) {
                                    Text("Third-party notices on GitHub")
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            }
        }
        when (modal) {
            SettingsPage.Pipeline -> SignalPathSheet(signal, onBackend, bitrate) { modal = null }
            SettingsPage.Eq -> SquigEqualizerSheet(signal) { modal = null }
            else -> Unit
        }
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
}

private fun Context.launchPage(intent: Intent) {
    runCatching { startActivity(intent) }.onFailure {
        Toast.makeText(this, "No app could open this page.", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun ArtworkSettings(library: LibraryState) {
    val context = LocalContext.current.applicationContext
    var bytes by remember { mutableStateOf<Long?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(revision) {
        val clearing = revision > 0
        bytes = null
        bytes = withContext(Dispatchers.IO) {
            if (clearing) ArtworkLoader.clearCache(context)
            ArtworkLoader.cacheSizeBytes(context)
        }
    }
    val albums by produceState<Int?>(null, library.tracks) {
        value = withContext(Dispatchers.Default) { library.tracks.distinctBy(::albumKey).size }
    }
    SettingsCard("ON THIS DEVICE") {
        SettingSummary("Artwork cache", bytes?.let(::formatBytes) ?: "Checking…")
        albums?.let { SettingSummary("Library index", library.tracks.size.toString() + " tracks · $it albums · " + library.playlists.size + " playlists") }
        OutlinedButton({ revision++ }, Modifier.fillMaxWidth(), enabled = (bytes ?: 0L) > 0L) { Text("Clear artwork cache") }
    }
}

@Composable
private fun SettingsRow(page: SettingsPage, signal: AudioSignalPathDiagnostics, identity: String, avatar: String?, open: () -> Unit) {
    val bitPerfect = page == SettingsPage.BitPerfect
    val device = signal.platformRoute.settings
    val context = LocalContext.current
    val canEdit = if (bitPerfect && device != null) {
        !PlaybackRuntime.outputBackend.collectAsStateWithLifecycle().value.isSwitching
    } else false
    val action = when {
        !bitPerfect -> Modifier.clickable(onClick = open)
        device == null -> Modifier
        else -> Modifier.toggleable(device.bitPerfectMode, enabled = canEdit, role = Role.Switch) { checked ->
            saveDeviceSettings(context, device) { copy(locked = checked) }
        }
    }
    val output = signal.openBackend()
    Row(Modifier.fillMaxWidth().then(action).padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        if (page == SettingsPage.Replay) ProfileAvatar(avatar, Modifier.size(44.dp))
        else Box(Modifier.size(34.dp).background(Color.White.copy(.06f), RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
            Glyph(page.symbol, Modifier.size(19.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (page == SettingsPage.Updates) stringResource(R.string.upd_title) else page.title, style = MaterialTheme.typography.titleSmall)
            val subtitle = when (page) {
                SettingsPage.Updates -> stringResource(R.string.upd_version, BuildConfig.VERSION_NAME)
                SettingsPage.Replay -> identity.ifBlank { page.subtitle }
                SettingsPage.Output -> if (output == null) page.subtitle else signal.outputName()
                SettingsPage.BitPerfect -> if (device == null) "Play local FLAC to configure this output" else page.subtitle
                else -> page.subtitle
            }
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (page == SettingsPage.Updates && com.sonora.data.SoftwareUpdates.session.release != null) BadgeText(stringResource(R.string.upd_new))
        if (page == SettingsPage.Output) {
            val usb = output == "USB isochronous" || (output != null && !signal.routeIsCandidate() &&
                ((signal.activeDevice()?.let(HardwareAudioProfiler::classify) ?: signal.platformRoute.profile?.takeIf {
                    it.deviceId == signal.routeId()
                }?.deviceClass) == HardwareDeviceClass.USB_DAC))
            if (usb) BadgeText("USB")
            Text(when {
                output == null -> "Idle"
                output.contains("Media3", true) -> "Media3"
                output.contains("AAudio", true) -> "AAudio"
                output.contains("AudioTrack", true) -> "AudioTrack"
                else -> output
            }, style = MaterialTheme.typography.labelMedium, modifier = Modifier.widthIn(max = 88.dp))
        }
        if (page == SettingsPage.Eq) {
            val slot = signal.platformRoute.eqSlot?.takeIf { output != null && device?.locked != true && it in 1..3 }
            Text(if (slot == null) "Off" else "Profile $slot", style = MaterialTheme.typography.labelMedium)
        }
        if (bitPerfect) {
            if (device != null) Switch(device.bitPerfectMode, null, enabled = canEdit)
        } else Glyph(Symbol.Chevron, Modifier.size(16.dp))
    }
}

@Composable
private fun BadgeText(value: String) {
    Text(value, Modifier.background(Color.White.copy(.09f), CircleShape).border(1.dp, hairline, CircleShape)
        .padding(horizontal = 9.dp, vertical = 4.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun Header(title: String) {
    Text(title, Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelSmall,
        color = muted, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
}

@Composable
internal fun SettingsCard(title: String, detail: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Header(title)
        Column(Modifier.fillMaxWidth().background(panel, groupShape).border(1.dp, hairline, groupShape).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!detail.isNullOrBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = muted)
            content()
        }
    }
}

@Composable
internal fun SettingChoices(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).background(Color.Black.copy(.4f), CircleShape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Text(label, Modifier.clip(CircleShape).background(if (active) Color.White else Color.Transparent)
                .selectable(active, role = Role.RadioButton) { select(index) }.padding(horizontal = 14.dp, vertical = 10.dp),
                color = if (active) Color.Black else muted, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun SettingToggle(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) { SettingSummary(title, detail) }
        Switch(checked, onCheckedChange = null)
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
