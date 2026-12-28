package com.sonora.ui

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.ui.graphics.TransformOrigin
import com.sonora.ui.theme.*
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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

import androidx.compose.ui.input.nestedscroll.nestedScroll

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
import com.sonora.player.ytmVideoIdOf
import com.sonora.ui.settings.YtmSignInDialog
import com.sonora.player.ReplayState
import com.sonora.player.YtmBrowseUiState
import com.sonora.player.YtmExploreUiState
import com.sonora.player.YtmHomeUiState
import com.sonora.player.YtmLibraryUiState
import com.sonora.player.YtmSearchUiState
import com.sonora.player.LibraryState
import com.sonora.player.SonoraSettings
import com.sonora.playback.PlaybackState
import com.sonora.ui.profile.*
import com.sonora.ui.settings.SettingsScreen
import com.sonora.ui.theme.GlassTokens
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.SonoraTokens
import com.sonora.ui.glass.*
import com.sonora.ui.components.LocalGlassAmbient
import com.sonora.ui.components.glassIsActive
import com.sonora.ui.components.miniPlayerProgress
import com.sonora.ui.components.rememberGlassAmbient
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.selection.selectableGroup
import kotlin.math.roundToInt

internal val panelEasing = SonoraMotion.FluidDecelerate

internal val LocalDockClearance = compositionLocalOf { 148.dp }
private val capsuleShape = RoundedCornerShape(percent = 50)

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
    radio: com.sonora.player.RadioRepository? = null,
    driveImport: com.sonora.data.DriveImport? = null,
    onRefreshYtmHome: () -> Unit = {}, onRefreshYtmLibrary: () -> Unit = {}, onRefreshYtmExplore: () -> Unit = {},
    onLoadYtmBrowse: (String, String?) -> Unit = { _, _ -> },
    onEnqueueTrack: (Track, Boolean) -> Unit = { _, _ -> },
    onFillSimilarQueue: () -> Unit = {},
    openNowPlayingRequest: Int = 0,
    onVisitYtmLibrary: () -> Unit = onRefreshYtmLibrary,
    onDeletePlaylist: (String) -> Unit = {},
    onCreateYtmPlaylist: suspend (String?, String, String) -> com.sonora.ui.library.PlaylistWriteError? = { _, _, _ -> com.sonora.ui.library.PlaylistWriteError.UNAVAILABLE },
    onAddToYtmPlaylist: suspend (com.sonora.data.Track?, com.sonora.data.YtmPlaylistCache) -> com.sonora.ui.library.PlaylistWriteError? = { _, _ -> com.sonora.ui.library.PlaylistWriteError.UNAVAILABLE },
    onDeleteYtmPlaylist: suspend (com.sonora.data.YtmPlaylistCache) -> com.sonora.ui.library.PlaylistWriteError? = { _ -> com.sonora.ui.library.PlaylistWriteError.UNAVAILABLE },
) {
    val context = LocalContext.current
    val backdrop = rememberLayerBackdrop()
    // Dock capture must survive Performance-profile downgrades (dock would
    // go flat black); only true reduced motion stops glass capture.
    val effects = !com.sonora.ui.theme.LocalReducedMotion.current && !com.sonora.ui.theme.SonoraAppMotion.systemAnimationsDisabled
    val resumed = glassIsActive()
    val capturePage = effects && resumed && android.os.Build.VERSION.SDK_INT >= 31
    val profilePrefs = remember(context) { context.getSharedPreferences("sonora_local_profile", android.content.Context.MODE_PRIVATE) }
    var customProfileName by remember(profilePrefs) { mutableStateOf(profilePrefs.readCustomProfileName()) }
    var profileAvatar by rememberSaveable { mutableStateOf(profilePrefs.getString("avatarUri", null)) }
    val showReplayName = rememberSaveable { mutableStateOf(true) }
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
    // Keep scroll and one-shot entrances while a detail is covered by another page.
    // A later visit after a pop gets a fresh detail, while tab roots stay saved.
    var previousStack by remember { mutableStateOf(stack) }
    LaunchedEffect(stack) {
        for (removed in previousStack - stack.toSet()) pageState.removeState(removed)
        previousStack = stack
    }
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
    var playlistTrack by remember { mutableStateOf<Track?>(null) }
    val menu = remember { ProfileMenuState() }
    val profile = menu.mounted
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
    val ambient = if (resumed) rememberGlassAmbient(thumbnail) else Color.Transparent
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
    val reduced = rememberReduceMotionEnabled()
    BackHandler(!now && !profile && pages.isEmpty() && root != BottomTab.Home) { back() }
    var playlistActions by remember { mutableStateOf(false) }
    var spotifyImport by remember { mutableStateOf(false) }
    var showYtmSignIn by remember { mutableStateOf(false) }
    val ytmSearchState by ytmSearch.collectAsStateWithLifecycle()
    val ytmHomeState by ytmHome.collectAsStateWithLifecycle()
    val rawYtmBrowseState by ytmBrowse.collectAsStateWithLifecycle()
    val rawYtmLibraryState by ytmLibrary.collectAsStateWithLifecycle()
    val ytmExploreState by ytmExplore.collectAsStateWithLifecycle()
    val driveSearchState by driveSearch.collectAsStateWithLifecycle()
    val radioSource = radio ?: remember(context) {
        val store = YtmAuthStore(context)
        com.sonora.player.RadioRepository(YtmInnerTubeClient(store)) { null }
    }
    // Sign-in and account switches already trigger a library sync in the model.
    LaunchedEffect(current.root, current.destination) {
        if ((current.destination == null && root == BottomTab.Library) || current.destination == "playlists") onVisitYtmLibrary()
    }
    val ytmStore = remember(context) { YtmAuthStore(context) }
    val scaffoldScope = rememberCoroutineScope()
    val ytmClient = remember(context) { YtmInnerTubeClient(ytmStore) }
    val authRevision by YtmAuthStore.changes.collectAsStateWithLifecycle()
    var radioMix by remember(authRevision) { mutableStateOf<com.sonora.ytm.Mix?>(null) }
    LaunchedEffect(current.destination, authRevision) {
        if (current.destination == "radioMix" && radioMix == null) back()
    }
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
    val channel = activeProfile?.second?.takeIf { ytmSignedIn }
    val ytmAccountAvatar = channel?.avatarUrl
    val accountName = activeProfile?.first?.name?.takeIf { ytmSignedIn }
    val resolvedName = resolveActiveProfileDisplayName(customProfileName, channel?.name, accountName)
    val profileDisplayName = resolvedName.displayName
    val ytmAccountHandle = channel?.handle.publicProfileHandle()
    val identity = remember(resolvedName, profileAvatar, ytmAccountHandle, ytmAccountAvatar) {
        com.sonora.ui.replay.replayIdentity(resolvedName.customName, profileAvatar,
            resolvedName.ytmName, handle = ytmAccountHandle, avatar = ytmAccountAvatar)
    }
    // The narrow lyric footer prefers the handle even if Replay hid it as a duplicate.
    val lyricIdentity = remember(identity, resolvedName.customName, ytmAccountHandle, ytmAccountAvatar) {
        if (resolvedName.customName != null || ytmAccountHandle == null) identity
        else identity?.copy(handle = ytmAccountHandle)
            ?: com.sonora.ui.replay.replayIdentity(null, null, profile = ytmAccountHandle, avatar = ytmAccountAvatar)
    }
    val profileAvatarUri = ytmAccountAvatar ?: profileAvatar
    // The account menu may have been unavailable during sign-in.
    val profileAttempts = remember { mutableMapOf<String, Long>() }
    LaunchedEffect(currentYtmKey, ytmAccountAvatar, ytmAccountHandle, resolvedName.ytmName) {
        val accountKey = currentYtmKey ?: return@LaunchedEffect
        val session = activeProfile?.first ?: return@LaunchedEffect
        val profile = activeProfile?.second ?: return@LaunchedEffect
        val now = android.os.SystemClock.elapsedRealtime()
        if (!ytmAccountAvatar.isNullOrBlank() && resolvedName.ytmName != null && ytmAccountHandle != null) return@LaunchedEffect
        if (now < (profileAttempts[accountKey] ?: 0L)) return@LaunchedEffect
        profileAttempts[accountKey] = now + 300_000L
        val revision = authRevision
        try {
            withContext(Dispatchers.IO) {
                val account = YtmParser.parseAccount(ytmClient.accountMenu()) ?: return@withContext
                if (YtmAuthStore.changes.value != revision) return@withContext
                val updated = profile.copy(
                    name = account.name.ifBlank { profile.name },
                    avatarUrl = account.artworkUrl ?: profile.avatarUrl,
                    handle = account.handle.publicProfileHandle() ?: profile.handle,
                )
                if (updated != profile) ytmStore.updateProfile(session.accountId, updated)
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            profileAttempts.remove(accountKey)
            throw cancel
        } catch (_: Exception) {
            return@LaunchedEffect
        }
    }
    val ytmSessions by key(profile, authRevision) {
        produceState<List<YtmAccountSession>?>(null) {
            if (profile) value = withContext(Dispatchers.IO) { ytmStore.sessions() }
        }
    }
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
    val navScroll = remember(density.density) { DockScroll(density.density) }
    val dialog = profile || create || playlistActions || spotifyImport || showYtmSignIn ||
        playlistTrack != null || signalInfo != null || removeFolder != null
    LaunchedEffect(current, dialog, playback.currentId != null) { navScroll.expand() }
    val motion = rememberPlayerMotion(now) { now = it }
    val skipFeedback = remember { SkipFeedback() }
    val skipDirection = rememberSkipDirection(playback.currentId, playback.queueIndex, playback.queue.size, skipFeedback)
    fun next() { skipFeedback.request(1, android.os.SystemClock.uptimeMillis()); onNext() }
    fun previous() { skipFeedback.request(-1, android.os.SystemClock.uptimeMillis()); onPrevious() }
    val drawCatalog by remember(motion) { derivedStateOf { motion.progress < 1f } }
    LaunchedEffect(openNowPlayingRequest) { if (openNowPlayingRequest > 0) motion.open() }
    LaunchedEffect(playback.currentId != null) {
        if (playback.currentId == null) {
            motion.miniCover = androidx.compose.ui.geometry.Rect.Zero
            motion.close()
        }
    }
    CompositionLocalProvider(LocalGlassAmbient provides ambient) {
    Surface(
        Modifier.fillMaxSize().profileBackdrop(menu).onSizeChanged { motion.height = it.height.coerceAtLeast(1).toFloat() },
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        // Keep the catalog measured for drag-to-dismiss, but skip drawing it behind the opaque player.
        Box(Modifier.fillMaxSize().then(if (now) Modifier.clearAndSetSemantics {} else Modifier)
            .drawWithContent { if (drawCatalog) drawContent() }) {
            CompositionLocalProvider(LocalDockClearance provides with(density) { dockHeight.toDp() }) {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    val scale = if (effects && !reduced) 1f - .045f * motion.progress else 1f
                    scaleX = scale
                    scaleY = scale
                // Record the page once. Scrims, floating controls and the profile stay outside.
                }.then(if (capturePage) Modifier.layerBackdrop(backdrop) else Modifier)
                    .nestedScroll(navScroll).background(MaterialTheme.colorScheme.background).topChromeInsets()) {
                    androidx.compose.animation.SharedTransitionLayout {
                    val shared = this
                    val navigation = updateTransition(current to stack.size, label = "catalog")
                    navigation.AnimatedContent(
                        contentKey = { it.first },
                        transitionSpec = {
                            val from = initialState.first
                            val to = targetState.first
                            val enter = SonoraMotion.FluidDecelerate
                            val exit = SonoraMotion.QuickExit
                            val tab = SonoraMotion.Tab
                            val direction = forward * tabDirection(tabPosition(from.root), tabPosition(to.root))
                            val origin = TransformOrigin(.9f, .95f)
                            val searchY = with(density) { 16.dp.roundToPx() }
                            val tabIn = with(density) { 14.dp.roundToPx() }
                            val tabOut = with(density) { 10.dp.roundToPx() }
                            when {
                                reduced -> EnterTransition.None togetherWith ExitTransition.None
                                direction != 0 && to.root == BottomTab.Search.rootId ->
                                    (fadeIn(tween(tab, easing = enter)) + scaleIn(tween(tab, easing = enter), .96f, origin) +
                                        slideInVertically(tween(tab, easing = enter)) { searchY }) togetherWith fadeOut(tween(tab))
                                direction != 0 && from.root == BottomTab.Search.rootId ->
                                    (fadeIn(tween(tab)) togetherWith (fadeOut(tween(tab, easing = exit)) +
                                        scaleOut(tween(tab), .96f, origin) + slideOutVertically(tween(tab)) { searchY }))
                                        .apply { targetContentZIndex = -1f }
                                direction != 0 -> (fadeIn(tween(tab, easing = enter)) +
                                    slideInHorizontally(tween(tab, easing = enter)) { direction * tabIn } +
                                    scaleIn(tween(tab, easing = enter), .985f)) togetherWith
                                    (fadeOut(tween(SonoraMotion.Micro, easing = exit)) +
                                        slideOutHorizontally(tween(SonoraMotion.Micro, easing = exit)) { -direction * tabOut })
                                else -> detailTransition(targetState.second > initialState.second, forward, reduced)
                            }.using(null)
                        },
                    ) { (route, depth) ->
                        val page = this
                        val dim by navigation.animateFloat({ tween(motionDuration(SonoraMotion.Detail, reduced), easing = SonoraMotion.FluidDecelerate) }, label = "depth") {
                            if (!reduced && it.first.root == route.root && it.second > depth) .35f else 0f
                        }
                        val active = route == current && !now && !dialog
                        CompositionLocalProvider(
                            LocalMotionActive provides active,
                            LocalCatalogPlaying provides (active && playback.playing),
                            LocalActiveTrack provides playback.currentId,
                            LocalAlbumMotion provides if (effects && !reduced) AlbumMotion(shared, page) else null,
                        ) {
                        val gesture = if (depth > 0) Modifier.detailBackPreview(active, ::back) else Modifier
                        Box(Modifier.fillMaxSize().then(gesture).background(MaterialTheme.colorScheme.background).drawWithContent {
                            drawContent()
                            if (dim > 0f) drawRect(Color.Black, alpha = dim)
                        }) {
                        val content = @Composable {
                            when {
                                route.wrapped -> {
                                    val stats by replay.collectAsStateWithLifecycle()
                                    if (stats.ready && stats.range.year != null) {
                                        com.sonora.ui.replay.ReplayDeck(stats, library.replayYears, onReplayRange, { back() }, identity,
                                            showName = showReplayName, reducedEffects = appSettings.reducedEffects)
                                    } else if (stats.ready) ReplayScreen(stats.summary, stats.range, onReplayRange, { back() },
                                        { onPlayGroup(it, false) }, { menu.show(null) }, profileDisplayName, profileAvatarUri,
                                        asOf = stats.asOf, shareIdentity = identity, showName = showReplayName, inventoryTracks = library.tracks.size,
                                        inventoryAlbums = library.tracks.distinctBy { com.sonora.ui.library.albumKey(it) }.size,
                                        inventoryHiRes = library.tracks.count { it.isHiRes })
                                }
                                route.destination == "settings" -> SettingsScreen(
                                    library, signal, appSettings, backupStatus, { back() }, onAppSettings, onBackend,
                                    onRefresh, onFullRescan, onAddFolder, onRemoveFolder, onExportBackup, onImportBackup,
                                    profileDisplayName, profileAvatarUri, { menu.show(null) }, { openWrapped() }, track?.bitrate,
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
                                    onAddToPlaylist = onAddToPlaylist,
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
                                    ytmBrowseState.takeIf { it.browseId == route.selection }
                                        ?: YtmBrowseUiState(browseId = route.selection, loading = true),
                                    ytmLibraryState.cachedPlaylists.find { it.browseId == route.selection }, { back() },
                                    { onLoadYtmBrowse(route.selection, null) }, onPlaySelection, onPlayGroup, onEnqueueTrack,
                                    onDeleteYtmPlaylist = onDeleteYtmPlaylist)
                                route.destination == "downloads" -> DownloadsScreen(
                                    onBack = { back() },
                                    onPlay = { tracks, id -> onPlaySelection(tracks, id) },
                                    onPlayGroup = onPlayGroup,
                                    onAddFolder = onAddFolder,
                                )
                                route.root == BottomTab.Radio.rootId && (route.destination == null || route.destination == "radioMix") ->
                                    RadioScreen(radioSource, currentYtmKey, library, ytmLibraryState,
                                        profileAvatarUri, menu::show, { showYtmSignIn = true },
                                        playback.currentId, playback.playing, playback.queue, onPlayGroup, onPlaySelection,
                                        if (route.destination == "radioMix") radioMix else null,
                                        { radioMix = it; open("radioMix", it.key) }, { back() }, onRefreshYtmLibrary)
                                route.destination == null && route.root == BottomTab.Search.rootId -> SearchScreen(
                                    query = searchQuery, onQuery = onQuery, focusRequester = searchFocus, onRefresh = onRefresh,
                                    active = active,
                                    catalogue = ytmExploreState, onRetry = onRefreshYtmExplore, onYtmMood = ::openYtmBrowse,
                                    library = library, searchResults = searchResults, currentId = playback.currentId,
                                    onOpen = ::open, onPlay = onPlaySelection,
                                    playing = playback.playing && !now, pauseLocal = { if (playback.playing) onToggle() },
                                    ytmSearchState = ytmSearchState, onPlayYtmSong = { playYtmSong(it) },
                                    driveSearchState = driveSearchState, onPlayDrive = { id, name -> playDrive(id, name) },
                                    driveImport = driveImport,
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
                                route.root == BottomTab.Home.rootId -> HomeScreen(library, { year -> openWrapped(ReplayRange(year)) }, menu::show, { onPlayGroup(it, false) }, onPlay, { open("album", it) }, onEnqueue, { signalInfo = it },
                                    onAddFolder, profileAvatarUri, playback.currentId, playback.playing && !now, { selectTab(BottomTab.Albums) },
                                    ytmSections = ytmHomeState.sections.takeIf { ytmHomeState.accountKey == currentYtmKey }.orEmpty(), ytmLibrary = ytmLibraryState,
                                    onPlayYtmSong = { playYtmSong(it) }, onEnqueueYtm = onEnqueueTrack,
                                    onYtmBrowse = { openYtmBrowse(it) })
                                else -> LibraryHome(library, { section -> open(listOf("tracks", "albums", "artists", "folders", "cue", "downloads")[section]) },
                                    { if (ytmSignedIn) openYtmBrowse("VLLM") else open("liked") }, { open("playlist", it) }, { playlistActions = true }, { open("playlists") }, { onPlaySelection(listOf(it), it.id) },
                                    { openWrapped(ReplayRange.Lifetime) }, menu::show, profileDisplayName, profileAvatarUri,
                                    profileHandle = ytmAccountHandle, ytm = ytmLibraryState, onYtm = { openYtmBrowse(it) }, onRefreshYtm = onRefreshYtmLibrary, onLegacy = { open("legacyPlaylist", it) }, onDeletePlaylist = onDeletePlaylist)
                            }
                        }
                        if (route.destination == null && !route.wrapped) {
                            // The outgoing grid still measures while the navigation hides on details.
                            // Keep its full padding until the scroll position has been saved.
                            CompositionLocalProvider(LocalDockClearance provides with(density) { rootDockHeight.toDp() }) {
                                pageState.SaveableStateProvider(route.root, content)
                            }
                        } else pageState.SaveableStateProvider(route, content)
                        }
                        }
                    }
                    }
                }
            }
            // Window z-order layer 2: scrims above content, below the dock.
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().height(28.dp)
                .background(com.sonora.ui.theme.SonoraTokens.scrimTopBrush(com.sonora.ui.theme.LocalPureAmoled.current)))
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    // Measure the complete stack including the system navigation inset exactly once.
                    .onSizeChanged {
                        dockHeight = it.height
                        if (showNavigation) rootDockHeight = it.height
                    }
                    .navigationBarsPadding().padding(top = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (library.loading) Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
                    Text(library.scanMessage.ifBlank { stringResource(R.string.scanning) }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                }
                library.error?.let { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                CompositionLocalProvider(LocalSonoraBackdropLayer provides backdrop.takeIf { capturePage },
                    LocalMotionActive provides (!now && !dialog)) {
                    BottomChrome(root, backdrop, showNavigation, playback.currentId != null,
                        compact = navScroll.compact && !dialog, reducedEffects = appSettings.reducedEffects,
                        onExpand = navScroll::expand, onSelect = {
                            if (it == BottomTab.Search && root == it) {
                                searchFocus.requestFocus()
                                keyboard?.show()
                            } else selectTab(it)
                        }) { placement, shrink, nextVisibility ->
                        MiniPlayerBar(playback, thumbnail, motion::open, onToggle, ::next, backdrop, motion, ::previous,
                            direction = skipDirection,
                            modifier = placement, shrink = shrink, nextVisibility = nextVisibility,
                            coverModifier = Modifier.onGloballyPositioned { motion.miniCover = it.boundsInRoot() },
                            positionMs = { playbackState.value.positionMs }, expandProgress = { motion.progress })
                    }
                }
            }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = motion.progress * .32f }
                .background(Color.Black))
        }
    }
    if (now) {
        val libraryTrack = remember(track, library.tracks) { library.tracks.firstOrNull { it.id == track?.id } }
        val browsable = libraryTrack?.takeIf { root != BottomTab.Search || it.uri.isLocalUri() }
        val cloudTrack = track?.let(::ytmVideoIdOf) != null && ytmSignedIn
        LaunchedEffect(cloudTrack, currentYtmKey) { if (cloudTrack) onVisitYtmLibrary() }
        val downloaded = remember(track, library.downloads) {
            val videoId = track?.streamVideoId
            track?.isDownloaded == true || library.downloads.any {
                it.uri == track?.uri || (videoId != null && it.videoId == videoId)
            }
        }
        fun browse(destination: String, selection: String? = null) {
            motion.close()
            open(destination, selection)
        }
        CompositionLocalProvider(LocalMotionActive provides !dialog) {
        NowPlayingScreen(playback, track, signal, playback.currentId in library.favorites,
            { playback.currentId?.let(onFavorite) }, { playlistTrack = track }, motion, onToggle, onSeek, ::next, ::previous, onRepeat, onShuffle, onBackend, onQueueSelect, library.tracks,
            direction = skipDirection,
            onMoveQueue = onMoveQueue, autoPlay = autoplay, onAutoPlay = { on ->
                autoplay = on
                // The end-of-queue effect must not request a second batch for this seed.
                if (on) { autoplayQueuedFor = playback.currentId; onFillSimilarQueue() }
            },
            theme = appSettings.playerTheme, onTheme = { onAppSettings(appSettings.copy(playerTheme = it)) },
            dynamicArtworkTint = appSettings.dynamicArtworkTint,
            showTechnicalSpecs = appSettings.showTechnicalSpecs,
            showReplayGainInfo = appSettings.showReplayGainInfo, thumbnail = thumbnail,
            positionMs = { playbackState.value.positionMs },
            offlineShuffleMode = appSettings.offlineShuffleMode,
            lyricIdentity = lyricIdentity,
            menuLinks = PlayerMenuLinks(
                enqueue = track?.let { song -> { next -> onEnqueueTrack(song, next) } },
                canAddToPlaylist = libraryTrack != null || (cloudTrack && ytmLibraryState.cachedPlaylists.isNotEmpty()),
                openAlbum = browsable?.takeIf { it.album.isNotBlank() && it.album == track?.album }?.let { song ->
                    { browse("album", albumKey(song)) }
                },
                openArtist = browsable?.takeIf { it.artist.isNotBlank() && it.artist == track?.artist }?.let { song ->
                    { browse("artist", song.artist) }
                },
                openDownloads = { browse("downloads") },
                downloaded = downloaded,
            ),
        )
        }
    }
    if (playlistActions) PlaylistActionSheet(ytmSignedIn, { playlistActions = false }, { create = true }, { spotifyImport = true }, onRefreshYtmLibrary)
    if (spotifyImport) SpotifyImportSheet({ spotifyImport = false }) { id -> spotifyImport = false; open("playlist", id) }
    if (create) {
        CreatePlaylistDialog(
            accountKey = rawYtmLibraryState.accountKey,
            remoteAvailable = true,
            onLocal = { name -> onCreatePlaylist(name); create = false },
            onRemote = { key, title, description -> onCreateYtmPlaylist(key, title, description) },
            onSignIn = { showYtmSignIn = true },
            onImport = { create = false; spotifyImport = true },
            onDismiss = { create = false },
        )
    }
    if (showYtmSignIn) YtmSignInDialog(
        store = ytmStore, client = ytmClient, initialCookie = activeProfile?.first?.cookie,
        onDismiss = { showYtmSignIn = false },
        onSuccess = { showYtmSignIn = false; onRefreshYtmLibrary() },
    )
    // Pin the selected song even if the queue advances while the picker is open.
    playlistTrack?.let { songTrack ->
        val localPlaylists = remember(songTrack.id, library.tracks, library.playlists) {
            if (library.tracks.any { it.id == songTrack.id }) library.playlists.filter { it.origin == null } else emptyList()
        }
        AddToPlaylistDialog(
            local = localPlaylists,
            remote = if (ytmSignedIn) ytmLibraryState.cachedPlaylists else emptyList(),
            canAddRemote = ytmVideoIdOf(songTrack) != null,
            onLocal = { onAddToPlaylist(it, songTrack.id) },
            onRemote = { playlist -> onAddToYtmPlaylist(songTrack, playlist) },
            onCreate = { create = true },
            onDismiss = { playlistTrack = null },
        )
    }
    if (profile) CompositionLocalProvider(LocalSonoraBackdropLayer provides backdrop.takeIf { capturePage }) {
        ProfilePopoverSheet(
            profileDisplayName, profileAvatarUri, library.loading, library.scanMessage,
            handle = ytmAccountHandle.orEmpty(),
            syncedFromYtm = resolvedName.synced,
            hasCustomName = resolvedName.customName != null,
            activeProfileKey = currentYtmKey,
            onNameChange = { value -> customProfileName = profilePrefs.saveProfileNameEdit(resolvedName, value) },
            onAvatarChange = { value -> profileAvatar = value; profilePrefs.edit { putString("avatarUri", value) } },
            onWrapped = { openWrapped() },
            onRescan = { onRefresh() },
            onSettings = { open("settings") },
            menu = menu,
            ytmSessions = ytmSessions,
            ytmActiveAccountId = activeProfile?.first?.accountId,
            onSelectYtmAccount = { accountId, profileId ->
                scaffoldScope.launch {
                    withContext(Dispatchers.IO) { ytmStore.select(accountId, profileId) }
                    YtmStreamResolver.onSessionChanged()
                }
            },
            onAddYtmAccount = { open("settings") },
            onManageYtmAccounts = { open("settings") },
        )
    }
    com.sonora.ui.update.UpdateHost()
    signalInfo?.let { item ->
        GlassAlertDialog(onDismissRequest = { signalInfo = null }, title = { Text("Source file") },
            text = { Text("${item.title}\n${item.formatLabel()}\n${if (item.channelCount > 0) "${item.channelCount} channels" else "Channels not reported"}\n\n${stringResource(R.string.signal_live)}") },
            confirmButton = { TextButton({ signalInfo = null; onPlay(item.id); motion.open() }) { Text("Play & view signal path") } },
            dismissButton = { TextButton({ signalInfo = null }) { Text(stringResource(R.string.done)) } })
    }
    removeFolder?.let { uri -> GlassAlertDialog(onDismissRequest = { removeFolder = null }, title = { Text(stringResource(R.string.remove_saved)) },
        text = { Text(stringResource(R.string.remove_explain)) },
        confirmButton = { TextButton({ onRemoveFolder(uri); removeFolder = null }) { Text(stringResource(R.string.remove)) } }, dismissButton = { TextButton({ removeFolder = null }) { Text(stringResource(R.string.cancel)) } }) }
    }
}

@Composable
fun MiniPlayerBar(
    playback: PlaybackState, thumbnail: android.graphics.Bitmap?, onOpen: () -> Unit, onToggle: () -> Unit,
    onNext: () -> Unit, backdrop: LayerBackdrop, pull: MiniPlayerPull, onPrevious: () -> Unit,
    modifier: Modifier = Modifier.padding(horizontal = 14.dp), coverModifier: Modifier = Modifier,
    positionMs: () -> Long = { playback.positionMs },
    expandProgress: () -> Float = { 0f },
    shrink: Float = 0f, nextVisibility: Float = 1f,
    direction: Int = 1,
) {
    val presses = remember { MutableInteractionSource() }
    val bufferingMotion = rememberLoopEnabled(playback.playing && playback.buffering) && !LocalReducedEffects.current
    val pillHeight = dockSize
    val artSize = 44.dp - 4.dp * shrink
    val inset = (pillHeight - artSize) / 2
    SonoraLiquidGlassSurface(modifier.fillMaxWidth().height(pillHeight)
        .sonoraPressScale(presses, .98f)
        .graphicsLayer {
            alpha = 1f - playerFade(expandProgress(), 0f, .18f)
        }, shape = capsuleShape, backdrop = backdrop) {
        Row(Modifier.fillMaxSize()
            .miniPlayerGestures(pull, onNext, onPrevious)
            .semantics {
                customActions = buildList {
                    add(CustomAccessibilityAction("Previous track") { onPrevious(); true })
                    if (nextVisibility < .5f && playback.queue.size > 1) add(CustomAccessibilityAction("Next track") { onNext(); true })
                }
            }
            .clickable(interactionSource = presses, indication = ripple(), onClickLabel = "Open Now Playing", onClick = onOpen)
            .padding(start = inset, end = 10.dp - 4.dp * shrink), verticalAlignment = Alignment.CenterVertically) {
            PlayerCover(thumbnail, Modifier.size(artSize).clip(CircleShape).then(coverModifier).graphicsLayer {
                alpha = 1f - playerFade(expandProgress(), 0f, .08f)
            }, trackId = playback.currentId, direction = direction)
            PlayerCredits(playback.title, playback.artist, Modifier.weight(1f).padding(start = 9.dp, end = 10.dp - 8.dp * shrink), direction) { title, artist ->
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    MiniPlayerLine(title, MaterialTheme.typography.titleSmall.copy(
                        fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold), Color.White)
                    MiniPlayerLine(artist, MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp, lineHeight = 14.sp), Color.White.copy(alpha = .9f))
                }
            }
            val transportPress = remember { MutableInteractionSource() }
            IconButton(onToggle, Modifier.size(48.dp).sonoraPressScale(transportPress).semantics {
                contentDescription = if (playback.playing) "Pause playback" else "Start playback"
            }, interactionSource = transportPress) {
                if (bufferingMotion) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp,
                    color = com.sonora.ui.theme.SonoraTokens.Accent, trackColor = Color.White.copy(alpha = .12f))
                else if (playback.buffering) Canvas(Modifier.size(20.dp).progressSemantics()) {
                    drawArc(SonoraTokens.Accent, -90f, 270f, false,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                }
                else PlayPauseGlyph(playback.playing)
            }
            if (nextVisibility > 0f) Box(Modifier.width(48.dp * nextVisibility)
                .wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { alpha = nextVisibility }) {
                SkipButton(Symbol.Next, onNext, 24.dp, Modifier.size(48.dp), enabled = playback.queue.size > 1 && nextVisibility >= .5f)
            }
        }
        LinearProgressIndicator(
            progress = { miniPlayerProgress(positionMs(), playback.durationMs) },
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(start = pillHeight / 2, end = pillHeight / 2, bottom = 3.dp).height(1.5.dp),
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
internal fun FloatingNavigation(
    selected: BottomTab, backdrop: LayerBackdrop, reducedEffects: Boolean = false,
    modifier: Modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp), shrink: Float = 0f,
    onSelect: (BottomTab) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val pillTabs = BottomTab.pillTabs
    val searchActive = selected == BottomTab.Search
    val targetIndex = pillTabs.indexOf(selected).coerceAtLeast(0)
    val pill = remember { GlassPillMotion(scope, targetIndex) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptic = LocalHapticFeedback.current
    val choose by rememberUpdatedState(onSelect)
    val reduceMotion = reducedEffects || rememberReduceMotionEnabled() || !glassIsActive() ||
        scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f
    LaunchedEffect(selected, reduceMotion) {
        pill.reduceMotion = reduceMotion
        if (reduceMotion || searchActive) pill.snapTo(targetIndex) else pill.animateTo(targetIndex)
    }

    BoxWithConstraints(modifier.height(dockSize)) {
        val gap = 8.dp * (1f - shrink)
        val capsuleWidth = (maxWidth - dockSize - gap).coerceAtLeast(0.dp)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            SonoraLiquidGlassSurface(Modifier.width(capsuleWidth).fillMaxHeight(), capsuleShape, backdrop = backdrop) { crop ->
                if (!searchActive) {
                    GlassSelectionPill(pill, crop, pillTabs.size, rtl, Modifier.matchParentSize()
                        .graphicsLayer { alpha = 1f - dockFraction(shrink, 0f, .55f) })
                }
                Row(Modifier.fillMaxSize().padding(TabInset).selectableGroup()
                    .pointerInput(rtl, haptic, searchActive) {
                        var position = 0f
                        var target = 0
                        val last = pillTabs.lastIndex.toFloat()
                        detectHorizontalDragGestures(
                            onDragStart = { start ->
                                val index = start.x * pillTabs.size / size.width.coerceAtLeast(1) - .5f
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
                            position += (if (rtl) -dx else dx) * pillTabs.size / size.width.coerceAtLeast(1)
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
                        val tabLabel = tab.localizedLabel()
                        val presses = remember { MutableInteractionSource() }
                        val pressed by presses.collectIsPressedAsState()
                        val scale by animateFloatAsState(when {
                            pressed -> 1.03f
                            active -> 1.04f
                            else -> 1f
                        }, spring(.82f, 900f), label = "tab icon")
                        Surface(onClick = {
                            if (!active) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            choose(tab)
                        }, selected = active, interactionSource = presses,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                                .semantics {
                                    role = Role.Tab
                                    this.selected = active
                                    if (tab == BottomTab.Radio) contentDescription = tabLabel
                                }, shape = CircleShape,
                            color = Color.Transparent, contentColor = if (active) ActiveChampagne else InactiveTab) {
                            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                                Glyph(tab.icon, Modifier.size(19.dp).graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    alpha = if (active) 1f else 1f - dockFraction(shrink, 0f, .56f)
                                })
                                Text(
                                    tabLabel,
                                    Modifier.graphicsLayer { alpha = 1f - dockFraction(shrink, 0f, .45f) },
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            val searchPresses = remember { MutableInteractionSource() }
            SonoraLiquidGlassSurface(Modifier.size(dockSize).sonoraPressScale(searchPresses), CircleShape, LiquidGlassTier.LENS, backdrop) {
                Surface(
                    onClick = {
                        if (!searchActive) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        choose(BottomTab.Search)
                    },
                    interactionSource = searchPresses,
                    shape = CircleShape, color = Color.Transparent,
                    contentColor = if (searchActive) ActiveChampagne else InactiveTab,
                    modifier = Modifier.fillMaxSize().semantics {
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
        }
    }
}
