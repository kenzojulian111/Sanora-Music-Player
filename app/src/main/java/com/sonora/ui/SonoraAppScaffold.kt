package com.sonora.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.unit.IntOffset
import androidx.core.content.edit
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sonora.core.audio.*
import com.sonora.data.Track
import com.sonora.data.history.*
import com.sonora.player.LibraryState
import com.sonora.player.SonoraSettings
import com.sonora.playback.PlaybackState
import com.sonora.ui.profile.ProfilePopoverSheet
import com.sonora.ui.settings.SettingsScreen
import com.sonora.ui.components.topChromeInsets
import com.sonora.ui.home.HomeScreen
import com.sonora.ui.library.*
import com.sonora.ui.library.CollectionDetailScreen
import com.sonora.ui.nowplaying.*
import com.sonora.ui.replay.ReplayScreen
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

internal val panelEasing = CubicBezierEasing(.215f, .61f, .355f, 1f)
internal val sheetSpring = spring<Float>(dampingRatio = .86f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)

private data class SonoraRoute(val root: Int, val destination: String?, val selection: String?, val wrapped: Boolean)

@Composable
@OptIn(ExperimentalHazeApi::class)
fun SonoraAppScaffold(
    library: LibraryState, playback: PlaybackState, signal: AudioSignalPathDiagnostics, backend: OutputBackend,
    hasPermission: Boolean, onPermission: () -> Unit, onSettings: () -> Unit,
    onRefresh: () -> Unit, onAddFolder: () -> Unit, onRemoveFolder: (String) -> Unit,
    onPlay: (String) -> Unit, onPlaySelection: (List<Track>, String) -> Unit, onPlayGroup: (List<Track>, Boolean) -> Unit,
    onEnqueue: (String, Boolean) -> Unit, onToggle: () -> Unit, onSeek: (Long) -> Unit,
    onNext: () -> Unit, onPrevious: () -> Unit, onQueueSelect: (Int) -> Unit, onMoveQueue: (Int, Int) -> Unit,
    replay: ReplaySummary, replayRange: ReplayRange, replayYears: List<Int>, onReplayRange: (ReplayRange) -> Unit,
    onFavorite: (String) -> Unit, onCreatePlaylist: (String) -> Unit,
    onAddToPlaylist: (String, String) -> Unit, onPinPlaylist: (String) -> Unit,
    onRepeat: () -> Unit, onShuffle: () -> Unit, onBackend: (OutputBackend) -> Unit,
    query: String, onQuery: (String) -> Unit, searchResults: List<Track>,
    appSettings: SonoraSettings, backupStatus: String,
    onAppSettings: (SonoraSettings) -> Unit, onFullRescan: () -> Unit,
    onExportBackup: () -> Unit, onImportBackup: () -> Unit,
) {
    val context = LocalContext.current
    val hazeState = remember { HazeState() }
    val profilePrefs = remember(context) { context.getSharedPreferences("sonora_local_profile", android.content.Context.MODE_PRIVATE) }
    var profileName by rememberSaveable { mutableStateOf(profilePrefs.getString("displayName", "Local Listener") ?: "Local Listener") }
    var profileAvatar by rememberSaveable { mutableStateOf(profilePrefs.getString("avatarUri", null)) }
    var root by rememberSaveable { mutableIntStateOf(0) }
    var destination by rememberSaveable { mutableStateOf<String?>(null) }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var now by rememberSaveable { mutableStateOf(false) }
    var wrapped by rememberSaveable { mutableStateOf(false) }
    var autoplay by rememberSaveable { mutableStateOf(false) }
    var autoplayQueuedFor by rememberSaveable { mutableStateOf<String?>(null) }
    var create by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf(false) }
    var signalInfo by remember { mutableStateOf<Track?>(null) }
    var removeFolder by remember { mutableStateOf<String?>(null) }
    val track = library.tracks.find { it.id == playback.currentId }
    val currentQueueIndex = playback.queue.indexOfFirst { it.id == playback.currentId }
    val upcomingCount = if (currentQueueIndex >= 0) playback.queue.size - currentQueueIndex - 1 else playback.queue.size
    LaunchedEffect(autoplay, playback.currentId, playback.queue.size, library.tracks.size) {
        val currentId = playback.currentId
        if (!autoplay) autoplayQueuedFor = null
        else if (currentId != null && upcomingCount == 0 && autoplayQueuedFor != currentId) {
            val queuedIds = playback.queue.mapTo(HashSet()) { it.id }
            library.tracks.filterNot { it.id in queuedIds }.shuffled().firstOrNull()?.let { nextTrack ->
                onEnqueue(nextTrack.id, false)
                autoplayQueuedFor = currentId
            }
        }
    }
    fun open(page: String, id: String? = null) { destination = page; selection = id; wrapped = false }
    fun openWrapped() { onReplayRange(ReplayRange.Yearly); wrapped = true; destination = null }
    fun back() {
        when {
            wrapped -> wrapped = false
            destination in listOf("album", "cueAlbum") -> { destination = if (root == 2) null else if (destination == "cueAlbum") "cue" else "albums"; selection = null }
            destination == "artist" -> { destination = "artists"; selection = null }
            destination == "folder" -> { destination = "folders"; selection = null }
            destination == "playlist" -> { destination = "playlists"; selection = null }
            destination != null -> { destination = null; selection = null }
            else -> root = 0
        }
    }
    BackHandler(wrapped || destination != null || root != 0) { back() }
    Surface(
        Modifier.fillMaxSize().hazeSource(hazeState),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().topChromeInsets()) {
                AnimatedContent(
                    targetState = SonoraRoute(root, destination, selection, wrapped),
                    transitionSpec = {
                        val direction = when {
                            initialState.root != targetState.root -> targetState.root.compareTo(initialState.root)
                            initialState.wrapped || targetState.destination == null && !targetState.wrapped -> -1
                            else -> 1
                        }
                        (fadeIn(tween(180)) + slideInHorizontally(tween(260, easing = panelEasing)) { direction * it / 12 }) togetherWith
                            (fadeOut(tween(130)) + slideOutHorizontally(tween(210, easing = panelEasing)) { -direction * it / 18 })
                    },
                    label = "root-page-transition",
                ) { route ->
                when {
                    route.wrapped -> ReplayScreen(replay, replayRange, replayYears, onReplayRange, { wrapped = false }, { onPlayGroup(it, false) }, { profile = true }, profileName, profileAvatar)
                    route.destination == "settings" -> SettingsScreen(
                        library, signal, backend, appSettings, backupStatus, { destination = null }, onAppSettings, onBackend,
                        onRefresh, onFullRescan, onAddFolder, onRemoveFolder, onExportBackup, onImportBackup,
                    )
                    route.destination in listOf("album", "cueAlbum", "playlist", "liked") -> CollectionDetailScreen(
                        destination = requireNotNull(route.destination),
                        selection = route.selection,
                        library = library,
                        currentId = playback.currentId,
                        onBack = { back() },
                        onPlay = onPlaySelection,
                        onPlayAll = onPlayGroup,
                        onEnqueue = onEnqueue,
                        onInfo = { signalInfo = it },
                        onFavorite = onFavorite,
                        onCreatePlaylist = { create = true },
                    )
                    route.destination != null || route.root in 2..3 -> LibraryBrowseScreen(
                        route.destination ?: if (route.root == 2) "albums" else "search", route.selection, library, playback.currentId, query, onQuery, searchResults,
                        { back() }, { page, id -> open(page, id) }, onPlaySelection, onPlayGroup, onRefresh, onAddFolder,
                        { removeFolder = it }, { create = true }, onPinPlaylist, hasPermission, onPermission, onSettings,
                        showBack = !(route.destination == null && route.root in 2..3),
                    )
                    route.root == 0 -> HomeScreen(library, { openWrapped() }, { profile = true }, { onPlayGroup(it, false) }, onPlay, { open("album", it) }, onEnqueue, { signalInfo = it }, onAddFolder, profileAvatar)
                    else -> LibraryHome(library, { section -> open(listOf("tracks", "albums", "artists", "folders", "cue")[section]) },
                        { open("liked") }, { open("playlist", it) }, { create = true }, { open("playlists") }, { openWrapped() }, { profile = true }, profileName, profileAvatar)
                }
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .72f)))).navigationBarsPadding().padding(top = 12.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (library.loading) Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
                Text(library.scanMessage.ifBlank { "Scanning local library…" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            }
            library.error?.let { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (playback.currentId != null) MiniPlayerBar(playback, track, { now = true }, onToggle, onNext, hazeState)
                FloatingNavigation(root, hazeState) { root = it; destination = null; selection = null; wrapped = false }
            }
        }
    }
    if (now) Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        NowPlayingScreen(playback, track, signal, backend, playback.currentId in library.favorites,
            { playback.currentId?.let(onFavorite) }, { more = true }, { now = false }, onToggle, onSeek, onNext, onPrevious, onRepeat, onShuffle, onBackend, onQueueSelect, library.tracks,
            onMoveQueue = onMoveQueue, autoPlay = autoplay, onAutoPlay = { autoplay = it },
            dynamicArtworkTint = appSettings.dynamicArtworkTint,
            showTechnicalSpecs = appSettings.showTechnicalSpecs,
            showReplayGainInfo = appSettings.showReplayGainInfo)
    }
    if (create) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { create = false }, title = { Text("New local playlist") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton({ onCreatePlaylist(name); create = false }, enabled = name.isNotBlank()) { Text("Create") } },
            dismissButton = { TextButton({ create = false }) { Text("Cancel") } })
    }
    if (more) AlertDialog(onDismissRequest = { more = false }, title = { Text("Add to playlist") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (library.playlists.isEmpty()) Text("Create a local playlist to collect your tracks.", style = MaterialTheme.typography.bodyMedium)
            library.playlists.forEach { p -> TextButton({ playback.currentId?.let { onAddToPlaylist(p.id, it) }; more = false }) { Text(p.name) } }
        }
    }, confirmButton = { TextButton({ more = false; create = true }) { Text("New playlist") } }, dismissButton = { TextButton({ more = false }) { Text("Done") } })
    if (profile) ProfilePopoverSheet(
        profileName, profileAvatar, library.loading, library.scanMessage,
        onNameChange = { value -> profileName = value; profilePrefs.edit { putString("displayName", value) } },
        onAvatarChange = { value -> profileAvatar = value; profilePrefs.edit { putString("avatarUri", value) } },
        onWrapped = { profile = false; openWrapped() },
        onRescan = { onRefresh() },
        onSettings = { profile = false; destination = "settings"; selection = null; wrapped = false },
        onDismiss = { profile = false },
    )
    signalInfo?.let { item ->
        AlertDialog(onDismissRequest = { signalInfo = null }, title = { Text("Source file") },
            text = { Text("${item.title}\n${item.formatLabel()}\n${if (item.channelCount > 0) "${item.channelCount} channels" else "Channels not reported"}\n\nLive output diagnostics are available while this track is playing.") },
            confirmButton = { TextButton({ signalInfo = null; onPlay(item.id); now = true }) { Text("Play & view signal path") } },
            dismissButton = { TextButton({ signalInfo = null }) { Text("Done") } })
    }
    removeFolder?.let { uri -> AlertDialog(onDismissRequest = { removeFolder = null }, title = { Text("Remove saved folder?") },
        text = { Text("This removes folder access and its library entries. Your audio files stay on the device.") },
        confirmButton = { TextButton({ onRemoveFolder(uri); removeFolder = null }) { Text("Remove") } }, dismissButton = { TextButton({ removeFolder = null }) { Text("Cancel") } }) }
}

@Composable
fun MiniPlayerBar(playback: PlaybackState, track: Track?, onOpen: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit, hazeState: HazeState) {
    GlassSurface(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(54.dp), shape = RoundedCornerShape(16.dp), hazeState = hazeState) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth().clickable(onClick = onOpen).padding(start = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                CoverArt(track, Modifier.size(38.dp), cornerRadius = 10.dp, pixels=128)
                Column(Modifier.weight(1f).padding(horizontal = 9.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(playback.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, lineHeight = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                    Text(playback.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 14.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onToggle, Modifier.semantics { contentDescription = if (playback.playing) "Pause playback" else "Start playback" }) {
                    AnimatedContent(
                        targetState = playback.playing,
                        transitionSpec = { fadeIn(tween(130)) togetherWith fadeOut(tween(90)) },
                        label = "mini-player-play-pause",
                    ) { playing -> Glyph(if (playing) Symbol.Pause else Symbol.Play) }
                }
                SymbolButton(Symbol.Next, "Next track", onNext, playback.queue.size > 1)
            }
            LinearProgressIndicator(progress = { if (playback.durationMs > 0) (playback.positionMs.toFloat() / playback.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth().height(2.dp), color = Color.White.copy(alpha = .65f), trackColor = Color.White.copy(alpha = .06f), gapSize = 0.dp, drawStopIndicator = {})
        }
    }
}

@Composable
private fun FloatingNavigation(selected: Int, hazeState: HazeState, onSelect: (Int) -> Unit) {
    GlassSurface(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(58.dp), shape = RoundedCornerShape(29.dp), hazeState = hazeState) {
        val indicator by animateFloatAsState(selected.toFloat(), spring(dampingRatio = .82f, stiffness = androidx.compose.animation.core.Spring.StiffnessMedium), label = "active tab")
        BoxWithConstraints(Modifier.fillMaxSize().padding(5.dp)) {
        val tabWidth = maxWidth / 4
        Box(Modifier.offset { IntOffset((tabWidth * indicator).roundToPx(), 0) }.width(tabWidth).fillMaxHeight().background(Color.White.copy(alpha = .13f), RoundedCornerShape(24.dp)))
        Row(Modifier.fillMaxSize()) {
            listOf("Home" to Symbol.Home, "Library" to Symbol.Library, "Albums" to Symbol.Album, "Search" to Symbol.Search).forEachIndexed { index, (label, icon) ->
                Surface(onClick = { onSelect(index) }, selected = selected == index, modifier = Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(24.dp),
                    color = Color.Transparent, contentColor = if (selected == index) Color.White else MaterialTheme.colorScheme.onSurfaceVariant) {
                    Column(Modifier.fillMaxSize().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Glyph(icon, Modifier.size(19.dp)); Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp))
                    }
                }
            }
        }
        }
    }
}
