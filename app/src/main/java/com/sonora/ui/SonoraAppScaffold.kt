package com.sonora.ui

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.graphicsLayer
import androidx.core.content.edit
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.clearAndSetSemantics

import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Brush

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonora.core.audio.*
import com.sonora.data.Track
import com.sonora.data.history.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.sonora.ytm.YtmAccountSession
import com.sonora.ytm.YtmProfile
import com.sonora.ytm.YtmAuthStore
import com.sonora.ytm.YtmInnerTubeClient
import com.sonora.ytm.YtmParser
import com.sonora.ytm.YtmStreamResolver
import com.sonora.player.ReplayState
import com.sonora.player.YtmBrowseUiState
import com.sonora.player.YtmExploreUiState
import com.sonora.player.YtmHomeUiState
import com.sonora.player.YtmLibraryUiState
import com.sonora.player.YtmSearchUiState
import com.sonora.player.LibraryState
import com.sonora.player.SonoraSettings
import com.sonora.playback.PlaybackState
import com.sonora.ui.profile.ProfilePopoverSheet
import com.sonora.ui.settings.SettingsScreen
import com.sonora.ui.theme.GlassTokens
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.SonoraTokens
import com.sonora.ui.components.dockGlass
import com.sonora.ui.components.topChromeInsets
import com.sonora.ui.home.HomeScreen
import com.sonora.ui.library.*
import com.sonora.ui.library.CollectionDetailScreen
import com.sonora.ui.nowplaying.*
import com.sonora.ui.replay.ReplayScreen

import com.sonora.ui.components.backdrop.backdrops.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.selection.selectableGroup
import kotlin.math.roundToInt

internal val panelEasing = CubicBezierEasing(.215f, .61f, .355f, 1f)
internal val sheetSpring = spring<Float>(dampingRatio = GlassTokens.damping, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)

internal val LocalDockClearance = compositionLocalOf { 148.dp }
private val dockTint = SonoraTokens.SurfaceGlassLight.copy(alpha = .72f)

private data class SonoraRoute(val root: Int, val destination: String?, val selection: String?, val wrapped: Boolean) : java.io.Serializable

@Composable
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
fun SonoraAppScaffold(
    library: LibraryState, playbackState: State<PlaybackState>, signal: AudioSignalPathDiagnostics,
    hasPermission: Boolean, onPermission: () -> Unit, onSettings: () -> Unit,
    onRefresh: () -> Unit, onAddFolder: () -> Unit, onRemoveFolder: (String) -> Unit,
    onPlay: (String) -> Unit, onPlaySelection: (List<Track>, String) -> Unit, onPlayGroup: (List<Track>, Boolean) -> Unit,
    onEnqueue: (String, Boolean) -> Unit, onToggle: () -> Unit, onSeek: (Long) -> Unit,
    onNext: () -> Unit, onPrevious: () -> Unit, onQueueSelect: (Int) -> Unit, onMoveQueue: (Int, Int) -> Unit,
    replay: StateFlow<ReplayState>, onReplayRange: (ReplayRange) -> Unit,
    onFavorite: (String) -> Unit, onCreatePlaylist: (String) -> Unit,
    onAddToPlaylist: (String, String) -> Unit, onPinPlaylist: (String) -> Unit,
    onRepeat: () -> Unit, onShuffle: () -> Unit, onBackend: (OutputBackend) -> Unit,
    query: String, onQuery: (String) -> Unit, searchResults: List<Track>,
    appSettings: SonoraSettings, backupStatus: String,
    onAppSettings: (SonoraSettings) -> Unit, onFullRescan: () -> Unit,
    onExportBackup: () -> Unit, onImportBackup: () -> Unit,
    ytmSearch: StateFlow<YtmSearchUiState> = MutableStateFlow(YtmSearchUiState()),
    ytmHome: StateFlow<YtmHomeUiState> = MutableStateFlow(YtmHomeUiState()),
    ytmBrowse: StateFlow<YtmBrowseUiState> = MutableStateFlow(YtmBrowseUiState()),
    ytmLibrary: StateFlow<YtmLibraryUiState> = MutableStateFlow(YtmLibraryUiState()),
    ytmExplore: StateFlow<YtmExploreUiState> = MutableStateFlow(YtmExploreUiState()),
    driveSearch: StateFlow<com.sonora.player.DriveSearchUiState> = MutableStateFlow(com.sonora.player.DriveSearchUiState()),
    onRefreshYtmHome: () -> Unit = {}, onRefreshYtmLibrary: () -> Unit = {}, onRefreshYtmExplore: () -> Unit = {},
    onLoadYtmBrowse: (String, String?) -> Unit = { _, _ -> },
    onEnqueueTrack: (Track, Boolean) -> Unit = { _, _ -> },
    onFillSimilarQueue: () -> Unit = {},
    openNowPlayingRequest: Int = 0,
    onVisitYtmLibrary: () -> Unit = onRefreshYtmLibrary,
    onDeletePlaylist: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val backdrop = rememberLayerBackdrop()
    val effects = !LocalReducedEffects.current
    val profilePrefs = remember(context) { context.getSharedPreferences("sonora_local_profile", android.content.Context.MODE_PRIVATE) }
    // A literal "null" got saved as the display name by an earlier build; never show it.
    var profileName by rememberSaveable { mutableStateOf(
        profilePrefs.getString("displayName", "Local Listener")?.takeIf { it.isNotBlank() && it != "null" } ?: "Local Listener"
    ) }
    var profileAvatar by rememberSaveable { mutableStateOf(profilePrefs.getString("avatarUri", null)) }
    val pageState = rememberSaveableStateHolder()
    var savedRoot by rememberSaveable { mutableIntStateOf(BottomTab.Home.rootId) }
    var pages by rememberSaveable { mutableStateOf(emptyList<SonoraRoute>()) }
    // A restored Explore detail should pop to the catalogue even with a stale search query.
    val searchPage = pages.indexOfLast { isSearchDestination(it.destination) }
    val restoredTab = resolveTab(savedRoot, pages.getOrNull(searchPage)?.destination)
    val root = restoredTab.tab
    val migrate = restoredTab.clearQuery || searchPage >= 0
    val stack = if (migrate) pages.drop(searchPage + 1).map { it.copy(root = root.rootId) } else pages
    val current = stack.lastOrNull() ?: SonoraRoute(root.rootId, null, null, false)
    val searchQuery = if (restoredTab.clearQuery) "" else query
    if (migrate) LaunchedEffect(Unit) {
        if (restoredTab.clearQuery) onQuery("")
        savedRoot = root.rootId
        pages = stack
    }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var now by rememberSaveable { mutableStateOf(false) }
    var autoplay by rememberSaveable { mutableStateOf(false) }
    var autoplayQueuedFor by rememberSaveable { mutableStateOf<String?>(null) }
    var create by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf(false) }
    var signalInfo by remember { mutableStateOf<Track?>(null) }
    var removeFolder by remember { mutableStateOf<String?>(null) }
    // Position ticks belong to the progress indicator and expanded player only.
    val playback by remember(playbackState) {
        derivedStateOf(structuralEqualityPolicy()) { playbackState.value.copy(positionMs = 0L) }
    }
    // Streamed tracks (YouTube Music "ytm:…", Qobuz "qobuz:…") are not in the
    // local library database, so fall back to the queue entry the player is
    // actually playing — otherwise their artwork resolves to null everywhere.
    val track = remember(library.tracks, playback.currentId, playback.queue, playback.queueIndex) {
        val active = playback.queue.getOrNull(playback.queueIndex)?.takeIf { it.id == playback.currentId }
            ?: playback.queue.firstOrNull { it.id == playback.currentId }
        active?.takeIf { it.uri.startsWith("ytm://") || it.isDownloaded }
            ?: library.tracks.find { it.id == playback.currentId } ?: active
    }
    val thumbnail = key(playback.currentId) { rememberCoverBitmap(track, 320) }
    val density = LocalDensity.current
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    var dockHeight by remember { mutableIntStateOf(0) }
    var rootDockHeight by rememberSaveable { mutableIntStateOf(0) }
    val showNavigation = current.destination == null && !current.wrapped
    LaunchedEffect(autoplay, playback.currentId, playback.queueIndex, playback.queue, library.tracks.size) {
        val upcomingCount = playback.queue.size - playback.firstUpcoming
        val currentId = playback.currentId
        if (!autoplay) autoplayQueuedFor = null
        else if (currentId != null && upcomingCount == 0 && autoplayQueuedFor != currentId) {
            // Queue ran dry with Auto on: refill it with similar songs
            // (same genre/type) instead of one random local track.
            onFillSimilarQueue()
            autoplayQueuedFor = currentId
        }
    }
    fun selectTab(tab: BottomTab) {
        savedRoot = tab.rootId
        pages = emptyList()
    }
    fun open(page: String, id: String? = null) {
        if (isSearchDestination(page)) {
            val destination = resolveTab(savedRoot, page)
            if (destination.clearQuery) onQuery("")
            selectTab(destination.tab)
            return
        }
        val route = SonoraRoute(root.rootId, page, id, page == "replay")
        val previous = pages.indexOf(route)
        pages = if (previous < 0) pages + route else pages.take(previous + 1)
    }
    fun openWrapped(range: ReplayRange = ReplayRange(ReplayYear.latest(library.replayYears).year)) { onReplayRange(range); open("replay") }
    fun back() {
        if (pages.isEmpty()) selectTab(BottomTab.Home) else pages = pages.dropLast(1)
    }
    BackHandler(pages.isNotEmpty() || root != BottomTab.Home) { back() }
    var playlistActions by remember { mutableStateOf(false) }
    var spotifyImport by remember { mutableStateOf(false) }
    val ytmSearchState by ytmSearch.collectAsStateWithLifecycle()
    val ytmHomeState by ytmHome.collectAsStateWithLifecycle()
    val rawYtmBrowseState by ytmBrowse.collectAsStateWithLifecycle()
    val rawYtmLibraryState by ytmLibrary.collectAsStateWithLifecycle()
    val ytmExploreState by ytmExplore.collectAsStateWithLifecycle()
    val driveSearchState by driveSearch.collectAsStateWithLifecycle()
    // Sign-in and account switches already trigger a library sync in the model.
    LaunchedEffect(current.root, current.destination) {
        if ((current.destination == null && root == BottomTab.Library) || current.destination == "playlists") onVisitYtmLibrary()
    }
    val ytmStore = remember(context) { YtmAuthStore(context) }
    val scaffoldScope = rememberCoroutineScope()
    val ytmClient = remember(context) { YtmInnerTubeClient(ytmStore) }
    val authRevision by YtmAuthStore.changes.collectAsStateWithLifecycle()
    // Drop the old identity immediately on switch. The initial read and each
    // subsequent refresh can involve the Android keystore and disk I/O.
    val activeProfile by key(authRevision) {
        produceState<Pair<YtmAccountSession, YtmProfile?>?>(null) {
            value = withContext(Dispatchers.IO) { ytmStore.activeProfileWithSession() }
        }
    }
    LaunchedEffect(current.root, current.destination, authRevision) {
        if (current.destination == null && root == BottomTab.Home) onRefreshYtmHome()
    }
    // Keep one request per account revision across details, tab switches and query edits.
    var browseRequested by remember(authRevision) { mutableStateOf(false) }
    val browsing = current.destination == null && root == BottomTab.Search && searchQuery.isBlank()
    LaunchedEffect(browsing, authRevision, ytmExploreState.loading) {
        if (browsing && !browseRequested && !ytmExploreState.loading) {
            browseRequested = true
            onRefreshYtmExplore()
        }
    }
    val ytmSignedIn = remember(activeProfile) {
        activeProfile?.first?.cookie?.let { YtmAuthStore.hasApiSid(it) } == true
    }
    val currentYtmKey = activeProfile?.first?.takeIf { ytmSignedIn }?.let {
        it.accountId + ":" + (it.activeProfileId ?: it.activeProfile?.profileId.orEmpty())
    }
    val ytmLibraryState = rawYtmLibraryState.takeIf { it.accountKey == currentYtmKey }
        ?: YtmLibraryUiState(accountKey = currentYtmKey)
    val ytmBrowseState = if (rawYtmBrowseState.browseId?.startsWith("VL") == true && rawYtmBrowseState.accountKey != currentYtmKey)
        YtmBrowseUiState(browseId = rawYtmBrowseState.browseId, loading = true) else rawYtmBrowseState
    // The active YouTube Music account is the single source of truth for the
    // profile header; the persisted local name/avatar apply only when signed out.
    // Treat the default "Local Listener"/"@local-audiophile" strings as unset so
    // an active account is never masked by a stale local default.
    val ytmAccountName = if (ytmSignedIn) activeProfile?.first?.name ?: activeProfile?.second?.name else null
    val ytmAccountHandle = if (ytmSignedIn) activeProfile?.second?.handle?.takeIf { it.isNotBlank() } else null
    val ytmAccountAvatar = if (ytmSignedIn) activeProfile?.second?.avatarUrl else null
    val profileDisplayName = if (ytmSignedIn && ytmAccountName != null) ytmAccountName else profileName

    val profileAvatarUri = if (ytmSignedIn && ytmAccountAvatar != null) ytmAccountAvatar else profileAvatar
    // Auto-backfill: refresh an active signed-in account's avatar/handle once
    // when it is still blank, silently failing when offline.
    val profileAttempts = remember { mutableMapOf<String, Long>() }
    LaunchedEffect(currentYtmKey, ytmAccountAvatar) {
        val accountKey = currentYtmKey ?: return@LaunchedEffect
        val session = activeProfile?.first ?: return@LaunchedEffect
        val profile = activeProfile?.second ?: return@LaunchedEffect
        val now = android.os.SystemClock.elapsedRealtime()
        if (!ytmAccountAvatar.isNullOrBlank() || now < (profileAttempts[accountKey] ?: 0L)) return@LaunchedEffect
        profileAttempts[accountKey] = now + 300_000L
        val revision = authRevision
        try {
            withContext(Dispatchers.IO) {
                val account = YtmParser.parseAccount(ytmClient.accountMenu()) ?: return@withContext
                if (YtmAuthStore.changes.value != revision) return@withContext
                val updated = profile.copy(avatarUrl = account.artworkUrl, handle = account.email.ifBlank { profile.handle })
                if (updated != profile) ytmStore.updateProfile(session.accountId, updated)
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            profileAttempts.remove(accountKey)
            throw cancel
        } catch (_: Exception) {
            return@LaunchedEffect
        }
    }
    var ytmSessions by remember { mutableStateOf<List<YtmAccountSession>>(emptyList()) }
    var ytmActiveAccountId by remember { mutableStateOf<String?>(null) }
    suspend fun reloadYtmSessions() {
        val loaded = withContext(Dispatchers.IO) { ytmStore.sessions() to ytmStore.activeAccountId() }
        ytmSessions = loaded.first
        ytmActiveAccountId = loaded.second
    }
    LaunchedEffect(profile) { if (profile) reloadYtmSessions() }
    fun openYtmBrowse(browseId: String, params: String? = null) {
        onLoadYtmBrowse(browseId, params)
        open("ytm", browseId)
    }
    fun playYtmSong(song: com.sonora.ytm.YtmSong) {
        val track = song.toTrack()
        onPlaySelection(listOf(track), track.id)
    }
    fun playDrive(id: String, name: String?) {
        val uri = com.sonora.playback.DriveLink.trackUri(id)
        // Best effort: the file's own metadata and embedded cover become the
        // queue entry's title/artist/duration/artwork. Time-boxed so a slow
        // Drive never blocks starting playback for long.
        scaffoldScope.launch {
            val meta = withTimeoutOrNull(8_000) {
                withContext(Dispatchers.IO) {
                    runCatching { com.sonora.playback.DriveStream.metadata(context, id) }
                        .onFailure { android.util.Log.w("SonoraDrive", "metadata unavailable for $id", it) }
                        .getOrNull()
                }
            }
            if (meta == null) android.util.Log.w("SonoraDrive", "metadata missing for $id; using listing name")
            val fallbackTitle = name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Google Drive audio"
            val track = Track(
                uri, uri,
                meta?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle,
                meta?.artist?.takeIf { it.isNotBlank() } ?: "Google Drive",
                meta?.album.orEmpty(),
                meta?.durationMs ?: 0L, null,
                meta?.artwork?.toString(),
            )
            onPlaySelection(listOf(track), track.id)
        }
    }
    var navCollapsed by remember { mutableStateOf(false) }
    val navDensity = androidx.compose.ui.platform.LocalDensity.current
    val navScroll = remember(navDensity) {
        val collapsePx = with(navDensity) { 12.dp.toPx() }
        val expandPx = with(navDensity) { 8.dp.toPx() }
        object : NestedScrollConnection {
            var accumulated = 0f
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (source != NestedScrollSource.UserInput) return androidx.compose.ui.geometry.Offset.Zero
                if (available.y != 0f && accumulated != 0f && (available.y < 0) != (accumulated < 0)) accumulated = 0f
                accumulated += available.y
                if (accumulated < -collapsePx) { navCollapsed = true; accumulated = 0f }
                else if (accumulated > expandPx) { navCollapsed = false; accumulated = 0f }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    LaunchedEffect(current.root, current.destination, current.wrapped) { navCollapsed = false }
    val motion = rememberPlayerMotion(now) { now = it }
    val drawCatalog by remember(motion) { derivedStateOf { motion.progress < 1f } }
    LaunchedEffect(openNowPlayingRequest) { if (openNowPlayingRequest > 0) motion.open() }
    LaunchedEffect(playback.currentId != null) {
        if (playback.currentId == null) {
            motion.miniCover = androidx.compose.ui.geometry.Rect.Zero
            motion.close()
        }
    }
    Surface(
        Modifier.fillMaxSize().onSizeChanged { motion.height = it.height.coerceAtLeast(1).toFloat() },
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        // Keep the catalog measured for drag-to-dismiss, but skip drawing it behind the opaque player.
        Box(Modifier.fillMaxSize().then(if (now) Modifier.clearAndSetSemantics {} else Modifier)
            .drawWithContent { if (drawCatalog) drawContent() }) {
            CompositionLocalProvider(LocalDockClearance provides with(density) { dockHeight.toDp() }) {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    val scale = if (effects) 1f - .045f * motion.progress else 1f
                    scaleX = scale
                    scaleY = scale
                }.then(if (effects) Modifier.layerBackdrop(backdrop) else Modifier)
                    .nestedScroll(navScroll).background(MaterialTheme.colorScheme.background).topChromeInsets()) {
                    androidx.compose.animation.SharedTransitionLayout {
                    val shared = this
                    AnimatedContent(
                        targetState = current,
                        transitionSpec = {
                            val direction = forward * when {
                                initialState.root != targetState.root -> targetState.root.compareTo(initialState.root)
                                initialState.wrapped || targetState.destination == null && !targetState.wrapped -> -1
                                else -> 1
                            }
                            if (!effects) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
                            else (fadeIn(tween(300)) + slideInHorizontally(tween(340)) { direction * it / 12 } + scaleIn(tween(340), initialScale = .975f)) togetherWith
                                (fadeOut(tween(180)) + slideOutHorizontally(tween(220)) { -direction * it / 20 } + scaleOut(tween(220), targetScale = .99f))
                        },
                        label = "root-page-transition",
                    ) { route ->
                        val page = this
                        CompositionLocalProvider(LocalAlbumMotion provides if (effects) AlbumMotion(shared, page) else null) {
                        val content = @Composable {
                            when {
                                route.wrapped -> {
                                    val stats by replay.collectAsStateWithLifecycle()
                                    if (stats.ready && stats.range.year != null) {
                                        com.sonora.ui.replay.ReplayDeck(stats, library.replayYears, onReplayRange, { back() })
                                    } else if (stats.ready) ReplayScreen(stats.summary, stats.range, { range ->
                                        onReplayRange(if (range.year == null) range else ReplayRange(ReplayYear.latest(library.replayYears).year))
                                    }, { back() },
                                        { onPlayGroup(it, false) }, { profile = true }, profileDisplayName, profileAvatarUri,
                                        inventoryTracks = library.tracks.size,
                                        inventoryAlbums = library.tracks.distinctBy { com.sonora.ui.library.albumKey(it) }.size,
                                        inventoryHiRes = library.tracks.count { it.isHiRes })
                                }
                                route.destination == "settings" -> SettingsScreen(
                                    library, signal, appSettings, backupStatus, { back() }, onAppSettings, onBackend,
                                    onRefresh, onFullRescan, onAddFolder, onRemoveFolder, onExportBackup, onImportBackup,
                                    profileDisplayName, profileAvatarUri, { profile = true }, { openWrapped() }, track?.bitrate,
                                    profileHandle = ytmAccountHandle,
                                )
                                route.destination in listOf("album", "cueAlbum", "playlist", "liked") -> CollectionDetailScreen(
                                    destination = requireNotNull(route.destination),
                                    selection = route.selection,
                                    library = if (route.root == BottomTab.Search.rootId) remember(library) { library.localSearchLibrary() } else library,
                                    currentId = playback.currentId,
                                    onBack = { back() },
                                    onPlay = onPlaySelection,
                                    onPlayAll = onPlayGroup,
                                    onEnqueue = onEnqueue,
                                    onInfo = { signalInfo = it },
                                    onFavorite = onFavorite,
                                    onCreatePlaylist = { create = true },
                                )
                                route.destination == "playlists" -> AllPlaylistsScreen(library, ytmLibraryState, { back() },
                                    { if (ytmSignedIn) openYtmBrowse("VLLM") else open("liked") },
                                    { open("playlist", it) }, { openYtmBrowse(it) }, { playlistActions = true }, onRefreshYtmLibrary,
                                    { open("legacyPlaylist", it) }, onDeletePlaylist = onDeletePlaylist)
                                route.destination == "legacyPlaylist" -> Column(Modifier.fillMaxSize()) {
                                    SymbolButton(Symbol.Back, "Back", { back() })
                                    ImportedPlaylists(initialPlaylistId = route.selection) { onPlaySelection(listOf(it), it.id) }
                                }
                                route.destination == "ytm" && route.selection?.startsWith("VL") == true -> YtmPlaylistDetailScreen(
                                    ytmBrowseState, ytmLibraryState.cachedPlaylists.find { it.browseId == route.selection }, { back() },
                                    { route.selection?.let { onLoadYtmBrowse(it, null) } }, onPlaySelection, onPlayGroup, onEnqueueTrack)
                                route.destination == "downloads" -> DownloadsScreen(
                                    onBack = { back() },
                                    onPlay = { tracks, id -> onPlaySelection(tracks, id) },
                                    onPlayGroup = onPlayGroup,
                                    onAddFolder = onAddFolder,
                                )
                                route.destination == null && route.root == BottomTab.Search.rootId -> SearchScreen(
                                    query = searchQuery, onQuery = onQuery, focusRequester = searchFocus, onRefresh = onRefresh,
                                    active = route == current && !now,
                                    catalogue = ytmExploreState, onRetry = onRefreshYtmExplore, onYtmMood = ::openYtmBrowse,
                                    library = library, searchResults = searchResults, currentId = playback.currentId,
                                    onOpen = ::open, onPlay = onPlaySelection,
                                    playing = playback.playing && !now, pauseLocal = { if (playback.playing) onToggle() },
                                    ytmSearchState = ytmSearchState, onPlayYtmSong = { playYtmSong(it) },
                                    driveSearchState = driveSearchState, onPlayDrive = { id, name -> playDrive(id, name) },
                                )
                                route.destination != null || route.root == BottomTab.Albums.rootId -> LibraryBrowseScreen(
                                    route.destination ?: "albums", route.selection,
                                    if (route.root == BottomTab.Search.rootId && route.destination == "artist") remember(library) { library.localSearchLibrary() } else library,
                                    playback.currentId,
                                    { back() }, { page, id -> open(page, id) }, onPlaySelection, onPlayGroup, onRefresh, onAddFolder,
                                    { removeFolder = it }, { playlistActions = true }, onPinPlaylist, onDeletePlaylist, hasPermission, onPermission, onSettings,
                                    playing = playback.playing && !now, showBack = route.destination != null,
                                    ytmBrowseState = ytmBrowseState,
                                )
                                route.root == BottomTab.Home.rootId -> HomeScreen(library, { year -> openWrapped(ReplayRange(year)) }, { profile = true }, { onPlayGroup(it, false) }, onPlay, { open("album", it) }, onEnqueue, { signalInfo = it },
                                    onAddFolder, profileAvatarUri, playback.currentId, playback.playing && !now, { selectTab(BottomTab.Albums) },
                                    ytmSections = ytmHomeState.sections.takeIf { ytmHomeState.accountKey == currentYtmKey }.orEmpty(), ytmLibrary = ytmLibraryState,
                                    onPlayYtmSong = { playYtmSong(it) }, onEnqueueYtm = onEnqueueTrack,
                                    onYtmBrowse = { openYtmBrowse(it) })
                                else -> LibraryHome(library, { section -> open(listOf("tracks", "albums", "artists", "folders", "cue", "downloads")[section]) },
                                    { if (ytmSignedIn) openYtmBrowse("VLLM") else open("liked") }, { open("playlist", it) }, { playlistActions = true }, { open("playlists") }, { onPlaySelection(listOf(it), it.id) },
                                    { openWrapped(ReplayRange.Lifetime) }, { profile = true }, profileDisplayName, profileAvatarUri,
                                    profileHandle = ytmAccountHandle, ytm = ytmLibraryState, onYtm = { openYtmBrowse(it) }, onRefreshYtm = onRefreshYtmLibrary, onLegacy = { open("legacyPlaylist", it) }, onDeletePlaylist = onDeletePlaylist)
                            }
                        }
                        if (route.destination == null && !route.wrapped) {
                            // The outgoing grid still measures while the navigation hides on details.
                            // Keep its full padding until the scroll position has been saved.
                            CompositionLocalProvider(LocalDockClearance provides with(density) { rootDockHeight.toDp() }) {
                                pageState.SaveableStateProvider(route.root, content)
                            }
                        } else content()
                        }
                    }
                    }
                }
            }
            // Window z-order layer 2: scrims above content, below the dock.
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().height(28.dp)
                .background(com.sonora.ui.theme.SonoraTokens.scrimTopBrush(com.sonora.ui.theme.LocalPureAmoled.current)))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(with(density) { dockHeight.toDp() } + 32.dp)
                .background(SonoraTokens.scrimBottomBrush(com.sonora.ui.theme.LocalPureAmoled.current)))
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    // Measure the complete stack including the system navigation inset exactly once.
                    .onSizeChanged {
                        dockHeight = it.height
                        if (showNavigation) rootDockHeight = it.height
                    }
                    .navigationBarsPadding().padding(top = 12.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (library.loading) Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
                    Text(library.scanMessage.ifBlank { stringResource(R.string.scanning) }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                }
                library.error?.let { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (playback.currentId != null) MiniPlayerBar(
                    playback, thumbnail, motion::open, onToggle, onNext, backdrop, motion, onPrevious,
                    coverModifier = Modifier.onGloballyPositioned { motion.miniCover = it.boundsInRoot() },
                    positionMs = { playbackState.value.positionMs },
                    expandProgress = { motion.progress },
                )
                // Bottom nav + detached search pill hide on sub-routes (spec §5.1).
                if (showNavigation) {
                    FloatingNavigation(root, backdrop, collapsed = navCollapsed && root != BottomTab.Search, onExpand = { navCollapsed = false }) {
                        if (it == BottomTab.Search && root == it) {
                            searchFocus.requestFocus()
                            keyboard?.show()
                        } else selectTab(it)
                    }
                }
            }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = motion.progress * .32f }
                .background(Color.Black))
        }
    }
    if (now) {
        NowPlayingScreen(playback, track, signal, playback.currentId in library.favorites,
            { playback.currentId?.let(onFavorite) }, { more = true }, motion, onToggle, onSeek, onNext, onPrevious, onRepeat, onShuffle, onBackend, onQueueSelect, library.tracks,
            onMoveQueue = onMoveQueue, autoPlay = autoplay, onAutoPlay = { on -> autoplay = on; if (on) onFillSimilarQueue() },
            theme = appSettings.playerTheme, onTheme = { onAppSettings(appSettings.copy(playerTheme = it)) },
            dynamicArtworkTint = appSettings.dynamicArtworkTint,
            showTechnicalSpecs = appSettings.showTechnicalSpecs,
            showReplayGainInfo = appSettings.showReplayGainInfo, thumbnail = thumbnail,
            positionMs = { playbackState.value.positionMs },
            offlineShuffleMode = appSettings.offlineShuffleMode,
        )
    }
    if (playlistActions) PlaylistActionSheet(ytmSignedIn, { playlistActions = false }, { create = true }, { spotifyImport = true }, onRefreshYtmLibrary)
    if (spotifyImport) SpotifyImportSheet({ spotifyImport = false }) { id -> spotifyImport = false; open("playlist", id) }
    if (create) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { create = false }, title = { Text(stringResource(R.string.new_playlist)) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.playlist_name)) }, singleLine = true) },
            confirmButton = { TextButton({ onCreatePlaylist(name); create = false }, enabled = name.isNotBlank()) { Text(stringResource(R.string.create)) } },
            dismissButton = { Row {
                TextButton({ create = false; spotifyImport = true }) { Text(stringResource(R.string.import_spotify)) }
                TextButton({ create = false }) { Text(stringResource(R.string.cancel)) }
            } })
    }
    if (more) AlertDialog(onDismissRequest = { more = false }, title = { Text(stringResource(R.string.add_playlist)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (library.playlists.isEmpty()) Text(stringResource(R.string.collect_tracks), style = MaterialTheme.typography.bodyMedium)
            library.playlists.forEach { p -> TextButton({ playback.currentId?.let { onAddToPlaylist(p.id, it) }; more = false }) { Text(p.name) } }
        }
    }, confirmButton = { TextButton({ more = false; create = true }) { Text(stringResource(R.string.new_playlist)) } }, dismissButton = { TextButton({ more = false }) { Text(stringResource(R.string.done)) } })
    if (profile) ProfilePopoverSheet(
        profileDisplayName, profileAvatarUri, library.loading, library.scanMessage,
        handle = ytmAccountHandle.orEmpty(),
        onNameChange = { value -> profileName = value; profilePrefs.edit { putString("displayName", value) } },
        onAvatarChange = { value -> profileAvatar = value; profilePrefs.edit { putString("avatarUri", value) } },
        onWrapped = { profile = false; openWrapped() },
        onRescan = { onRefresh() },
        onSettings = { profile = false; open("settings") },
        onDismiss = { profile = false },
        ytmSessions = ytmSessions,
        ytmActiveAccountId = ytmActiveAccountId,
        onSelectYtmAccount = { accountId, profileId ->
            scaffoldScope.launch {
                withContext(Dispatchers.IO) { ytmStore.select(accountId, profileId) }
                YtmStreamResolver.onSessionChanged()
                reloadYtmSessions()
            }
        },
        onAddYtmAccount = { profile = false; open("settings") },
        onManageYtmAccounts = { profile = false; open("settings") },
    )
    com.sonora.ui.update.UpdateHost()
    signalInfo?.let { item ->
        AlertDialog(onDismissRequest = { signalInfo = null }, title = { Text("Source file") },
            text = { Text("${item.title}\n${item.formatLabel()}\n${if (item.channelCount > 0) "${item.channelCount} channels" else "Channels not reported"}\n\n${stringResource(R.string.signal_live)}") },
            confirmButton = { TextButton({ signalInfo = null; onPlay(item.id); motion.open() }) { Text("Play & view signal path") } },
            dismissButton = { TextButton({ signalInfo = null }) { Text(stringResource(R.string.done)) } })
    }
    removeFolder?.let { uri -> AlertDialog(onDismissRequest = { removeFolder = null }, title = { Text(stringResource(R.string.remove_saved)) },
        text = { Text(stringResource(R.string.remove_explain)) },
        confirmButton = { TextButton({ onRemoveFolder(uri); removeFolder = null }) { Text(stringResource(R.string.remove)) } }, dismissButton = { TextButton({ removeFolder = null }) { Text(stringResource(R.string.cancel)) } }) }
}

@Composable
fun MiniPlayerBar(
    playback: PlaybackState, thumbnail: android.graphics.Bitmap?, onOpen: () -> Unit, onToggle: () -> Unit,
    onNext: () -> Unit, backdrop: LayerBackdrop, pull: MiniPlayerPull, onPrevious: () -> Unit,
    modifier: Modifier = Modifier, coverModifier: Modifier = Modifier,
    positionMs: () -> Long = { playback.positionMs },
    expandProgress: () -> Float = { 0f },
) {
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .98f else 1f, com.sonora.ui.theme.SonoraMotion.springMicro(), label = "mini-player press")
    val miniPlayerShape = RoundedCornerShape(50)
    val pillHeight = 64.dp
    val artSize = 48.dp
    val inset = (pillHeight - artSize) / 2
    Box(modifier.fillMaxWidth().padding(horizontal = 14.dp).height(pillHeight)
        .miniPlayerGestures(pull, onNext, onPrevious)
        .semantics { customActions = listOf(CustomAccessibilityAction("Previous track") { onPrevious(); true }) }
        .graphicsLayer {
            scaleX = scale; scaleY = scale
            alpha = 1f - playerFade(expandProgress(), 0f, .18f)
        }
        .dockGlass(miniPlayerShape, backdrop, allowRefraction = false)
        .clip(miniPlayerShape)
        .background(Color(0xFF141416).copy(alpha = .94f))
        .clickable(interactionSource = presses, indication = null, onClickLabel = "Open Now Playing", onClick = onOpen)) {
        // Center the 48 dp cover and controls in the 64 dp pill, leaving the full height for scaled text.
        Row(Modifier.fillMaxSize().padding(horizontal = inset), verticalAlignment = Alignment.CenterVertically) {
            CoverBitmap(thumbnail, Modifier.size(artSize).clip(CircleShape).then(coverModifier).graphicsLayer {
                alpha = 1f - playerFade(expandProgress(), 0f, .08f)
            }, cornerRadius = 0.dp)
            Column(Modifier.weight(1f).padding(start = 9.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                MiniPlayerLine(playback.title, MaterialTheme.typography.titleSmall.copy(
                    fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold), Color.White)
                MiniPlayerLine(playback.artist, MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp, lineHeight = 14.sp), Color.White.copy(alpha = .9f))
            }
            IconButton(onToggle, Modifier.size(48.dp).semantics {
                contentDescription = if (playback.playing) "Pause playback" else "Start playback"
            }) {
                if (playback.buffering) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp,
                    color = com.sonora.ui.theme.SonoraTokens.Accent, trackColor = Color.White.copy(alpha = .12f))
                else Glyph(if (playback.playing) Symbol.Pause else Symbol.Play)
            }
            SkipButton(Symbol.Next, onNext, 24.dp, Modifier.size(48.dp), enabled = playback.queue.size > 1)
        }
        LinearProgressIndicator(
            progress = { if (playback.durationMs > 0) (positionMs().toFloat() / playback.durationMs).coerceIn(0f, 1f) else 0f },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = pillHeight / 2).height(1.5.dp),
            color = com.sonora.ui.theme.SonoraTokens.Accent, trackColor = Color.White.copy(alpha = .06f),
            gapSize = 0.dp, drawStopIndicator = {},
        )
    }
}

internal fun miniPlayerLabel(text: String): String = text.trim().replace('\n', ' ').replace('\r', ' ')

@Composable
private fun MiniPlayerLine(text: String, style: TextStyle, color: Color) {
    Text(miniPlayerLabel(text), modifier = Modifier.fillMaxWidth(),
        style = style, color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun FloatingNavigation(selected: BottomTab, backdrop: LayerBackdrop, collapsed: Boolean = false, onExpand: () -> Unit = {}, onSelect: (BottomTab) -> Unit) {
    val scope = rememberCoroutineScope()
    val pillTabs = BottomTab.pillTabs
    val searchActive = selected == BottomTab.Search
    val targetIndex = pillTabs.indexOf(selected).coerceAtLeast(0)
    val pill = remember { GlassPillMotion(scope, targetIndex) }
    val bar = rememberLayerBackdrop()
    val tabs = rememberLayerBackdrop()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptic = LocalHapticFeedback.current
    val choose by rememberUpdatedState(onSelect)
    val fill = Color.White.copy(alpha = .16f)
    val lifted = !searchActive && !collapsed && !LocalReducedEffects.current &&
        com.sonora.ui.theme.LocalRenderingProfile.current == com.sonora.ui.theme.SonoraRenderProfile.Ultra &&
        android.os.Build.VERSION.SDK_INT >= 33 && !pill.isFlat
    val reduceMotion = LocalReducedEffects.current || scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f
    LaunchedEffect(selected, reduceMotion) {
        pill.reduceMotion = reduceMotion
        if (reduceMotion || searchActive) pill.snapTo(targetIndex) else pill.animateTo(targetIndex)
    }

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(60.dp)) {
        val searchSize = 60.dp
        val capsuleWidth by androidx.compose.animation.core.animateDpAsState(
            if (collapsed) searchSize else maxWidth - searchSize - 8.dp,
            com.sonora.ui.theme.SonoraMotion.springSpatial(), label = "nav capsule width")
        val step = (capsuleWidth - 10.dp) / pillTabs.size
        SideEffect { pill.stepDp = step.value }
        val rest = with(LocalDensity.current) { Size(step.toPx(), GlassTokens.touch.toPx()) }
        val raised = rest * (67f / 48f)
        val placement = Modifier.matchParentSize().padding(5.dp).pillPlacement(
            center = {
                val index = if (rtl) pillTabs.lastIndex - pill.position else pill.position
                Offset((index + .5f) * rest.width, rest.height / 2)
            },
            size = { pill.liveSize(rest, raised) },
        )
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(capsuleWidth).fillMaxHeight().dockGlass(CircleShape, backdrop, if (lifted) bar else null).background(dockTint)) {
                if (!lifted && !collapsed && !searchActive) Box(placement
                    .background(fill, CircleShape)
                    .border(.75.dp, Brush.verticalGradient(listOf(Color.White.copy(.35f),Color.White.copy(.10f),Color.White.copy(.22f))), CircleShape))
                if (collapsed) {
                    Surface(onClick = onExpand, shape = CircleShape, color = Color.Transparent,
                        contentColor = GlassTokens.selected,
                        modifier = Modifier.fillMaxSize().semantics { role = Role.Tab; this.selected = true; contentDescription = selected.label }) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Glyph(selected.icon, Modifier.size(21.dp))
                        }
                    }
                } else Row(Modifier.fillMaxSize().padding(5.dp).selectableGroup()
                    .then(if (lifted) Modifier.layerBackdrop(tabs) else Modifier)
                    .pointerInput(rtl, haptic, searchActive) {
                        var position = 0f
                        var target = 0
                        val last = pillTabs.lastIndex.toFloat()
                        detectHorizontalDragGestures(
                            onDragStart = { start ->
                                val index = start.x * pillTabs.size / size.width - .5f
                                position = when {
                                    !searchActive -> pill.position
                                    rtl -> last - index
                                    else -> index
                                }.coerceIn(0f, last)
                                target = position.roundToInt()
                                pill.startDrag()
                            },
                            onDragCancel = { pill.release(pill.index) },
                            onDragEnd = {
                                val changed = searchActive || target != pill.index
                                pill.release(target)
                                if (changed) choose(pillTabs[target])
                            },
                        ) { change, dx ->
                            change.consume()
                            position += (if (rtl) -dx else dx) * pillTabs.size / size.width
                            val bounded = position.coerceIn(0f, last)
                            pill.dragTo(bounded)
                            if (target != bounded.roundToInt()) {
                                target = bounded.roundToInt()
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        }
                    }) {
                    pillTabs.forEach { tab ->
                        val active = selected == tab
                        val presses = remember { MutableInteractionSource() }
                        val pressed by presses.collectIsPressedAsState()
                        val scale by animateFloatAsState(when {
                            pressed -> 1.03f
                            active -> 1.04f
                            else -> 1f
                        }, spring(.82f, 900f), label = "tab icon")
                        Surface(onClick = { onSelect(tab) }, selected = active, interactionSource = presses,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                                .semantics { role = Role.Tab; this.selected = active }, shape = CircleShape,
                            color = Color.Transparent, contentColor = if (active) GlassTokens.selected else GlassTokens.inactive) {
                            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                                Glyph(tab.icon, Modifier.size(19.dp).graphicsLayer { scaleX = scale; scaleY = scale })
                                Text(
                                    tab.label,
                                    Modifier.graphicsLayer { alpha = ((capsuleWidth - searchSize) / 24.dp).coerceIn(0f, 1f) },
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            val searchPresses = remember { MutableInteractionSource() }
            val searchPressed by searchPresses.collectIsPressedAsState()
            val searchScale by animateFloatAsState(if(searchPressed) 1.03f else 1f, com.sonora.ui.theme.SonoraMotion.springMicro(), label="search glass press")
            Surface(
                onClick = { choose(BottomTab.Search) },
                interactionSource = searchPresses,
                shape = CircleShape, color = Color.Transparent,
                contentColor = if (searchActive) com.sonora.ui.theme.SonoraTokens.Accent else GlassTokens.inactive,
                modifier = Modifier.size(searchSize)
                    .dockGlass(CircleShape, backdrop).background(dockTint)
                    .graphicsLayer { scaleX=searchScale;scaleY=searchScale }
                    .semantics {
                        role = Role.Tab
                        this.selected = searchActive
                        text = AnnotatedString(BottomTab.Search.label)
                        contentDescription = BottomTab.Search.label
                    },
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Glyph(BottomTab.Search.icon, Modifier.size(21.dp))
                }
            }
        }
        if (lifted) GlassSelectionPill(pill, fill, backdrop, bar, tabs, placement)
    }
}
