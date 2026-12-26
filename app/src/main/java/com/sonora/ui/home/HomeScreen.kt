package com.sonora.ui.home

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import com.sonora.R
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.player.LibraryState
import com.sonora.player.YtmLibraryUiState
import com.sonora.ytm.YtmHomeSection
import com.sonora.ytm.YtmParser
import com.sonora.ytm.YtmShelfItem
import com.sonora.ytm.YtmSong
import com.sonora.ui.*
import com.sonora.ui.library.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.SonoraMotion
import com.sonora.ui.theme.SonoraTokens
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.lazy.rememberLazyListState
import com.sonora.data.history.ReplayYear
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.sonora.BuildConfig
import com.sonora.data.history.formatReplayPillLabel
import com.sonora.data.history.resolveHomeReplayYear
import com.sonora.ui.replay.ReplayThemeSpec

@Composable
fun HomeScreen(
    library: LibraryState, onWrapped: (Int) -> Unit, onProfile: () -> Unit,
    onPlay: (List<Track>) -> Unit, onTrack: (String) -> Unit, onAlbum: (String) -> Unit,
    onEnqueue: (String, Boolean) -> Unit, onInfo: (Track) -> Unit, onAddFolder: () -> Unit,
    profileAvatar: String?, currentId: String?, playing: Boolean, onAlbums: () -> Unit,
    ytmSections: List<YtmHomeSection> = emptyList(),
    ytmLibrary: YtmLibraryUiState = YtmLibraryUiState(),
    onPlayYtmSong: (YtmSong) -> Unit = {},
    onEnqueueYtm: (Track, Boolean) -> Unit = { _, _ -> },
    onYtmBrowse: (String) -> Unit = {},
) {
    val recent = remember(library.history, library.tracks) { recentTracks(library) }
    val mostPlayed = remember(library.history, library.tracks) { mostPlayedTracks(library) }
    val albumGroups = remember(library.tracks) { library.tracks.groupBy(::albumKey) }
    val albums = remember(albumGroups) { albumGroups.values.sortedBy { it.first().album } }
    fun albumOf(track: Track?) = track?.let { albumGroups[albumKey(it)] }.orEmpty()
    val release = remember(library.tracks) { recentRelease(library.tracks) }
    val hires = remember(library.tracks) { spotlight(library.tracks, release) }
    val resources = LocalResources.current
    var moodMessage by remember { mutableStateOf<String?>(null) }
    var homeFilter by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("All") }
    // Pull-to-reveal filter bar (spec §5.6 refinement): hidden by default,
    // revealed only by overscroll pull-down at the top of the list. The slot
    // height/alpha are driven in layout/graphicsLayer phases from reveal
    // only, so scrubbing the pull never recomposes the home content.
    val reveal = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val reducedNow by rememberUpdatedState(LocalReducedEffects.current)
    // Header life: year rollover refresh on ON_RESUME (the app may survive
    // midnight), and lifecycle-gated calm animations that fully stop in
    // background / reduced-motion (static, sharp rendering then).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifeState by lifecycle.currentStateAsState()
    val isResumed = lifeState.isAtLeast(Lifecycle.State.RESUMED)
    var resumeTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resumeTick++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // DEBUG-only: long-press the pill to simulate next year and verify the
    // '26 -> '27 rollover without changing the device clock.
    var debugNextYear by remember { mutableStateOf(false) }
    val systemYear = remember(resumeTick) { java.time.Year.now().value }
    val currentYear = if (debugNextYear) systemYear + 1 else systemYear
    val pillYear = resolveHomeReplayYear(currentYear, library.replayYears)
    val pillTheme = remember(pillYear) { ReplayThemeSpec(pillYear) }
    val wordmarkReveal = remember { Animatable(0f) }
    val wordmarkSweep = remember { Animatable(0f) }
    val borderAngle = remember { Animatable(0f) }
    val arrowNudge = remember { Animatable(0f) }
    val pillPresses = remember { MutableInteractionSource() }
    val pillPressed by pillPresses.collectIsPressedAsState()
    val pillScale by animateFloatAsState(if (pillPressed) .95f else 1f, spring(.55f, 550f), label = "replay pill press")
    LaunchedEffect(Unit) {
        if (reducedNow) wordmarkReveal.snapTo(1f) else wordmarkReveal.animateTo(1f, tween(350))
    }
    LaunchedEffect(isResumed, reducedNow) {
        if (!isResumed || reducedNow) return@LaunchedEffect
        while (isActive) {
            wordmarkSweep.snapTo(-.35f)
            wordmarkSweep.animateTo(1.35f, tween(1250))
            delay(7500)
        }
    }
    LaunchedEffect(isResumed, reducedNow) {
        if (!isResumed || reducedNow) return@LaunchedEffect
        while (isActive) {
            borderAngle.snapTo(0f)
            borderAngle.animateTo(360f, tween(7000, easing = LinearEasing))
        }
    }
    LaunchedEffect(isResumed, reducedNow) {
        if (!isResumed || reducedNow) return@LaunchedEffect
        delay(4000)
        while (isActive) {
            arrowNudge.animateTo(1f, tween(350))
            arrowNudge.animateTo(0f, tween(350))
            delay(6500)
        }
    }
    val revealFullPx = with(androidx.compose.ui.platform.LocalDensity.current) { 72.dp.toPx() }
    val filterHidden by remember { derivedStateOf { reveal.value <= 0.001f } }
    val filterScroll = remember {
        object : NestedScrollConnection {
            var ticked = false
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    val target = (reveal.value + (available.y * 0.55f) / revealFullPx).coerceIn(0f, 1f)
                    scope.launch { reveal.snapTo(target) }
                    val crossed = target >= 0.55f
                    if (crossed && !ticked) { ticked = true; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    if (!crossed) ticked = false
                }
                return Offset.Zero
            }
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || reveal.value <= 0f || available.y >= 0f) return Offset.Zero
                val consumed = maxOf(available.y, -reveal.value * revealFullPx)
                scope.launch { reveal.snapTo((reveal.value + consumed / revealFullPx).coerceIn(0f, 1f)) }
                return Offset(0f, consumed)
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val target = if (reveal.value >= 0.55f) 1f else 0f
                scope.launch {
                    if (reducedNow) reveal.snapTo(target)
                    else reveal.animateTo(target, spring(0.80f, 380f))
                }
                return Velocity.Zero
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val updates = com.sonora.data.SoftwareUpdates.session
                val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 390 ||
                    androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
                val activeFilter = homeFilter != "All" && filterHidden
                Image(androidx.compose.ui.res.painterResource(com.sonora.R.drawable.sonora_logo), null, Modifier.size(34.dp))
                if (!activeFilter && (updates.release == null || !compact))
                    Text("SONORA", Modifier.padding(start = 7.dp)
                        .graphicsLayer {
                            val p = wordmarkReveal.value
                            alpha = p; scaleX = .96f + .04f * p; scaleY = scaleX
                            translationY = (1f - p) * 4.dp.toPx()
                        }
                        .drawWithCache {
                            val sweepBrush = Brush.linearGradient(listOf(
                                Color.Transparent, Color(0xFFE9D9B0).copy(alpha = .55f), Color.Transparent))
                            onDrawWithContent {
                                drawContent()
                                if (!reducedNow) {
                                    val p = wordmarkSweep.value
                                    if (p in -.3f..1.3f) withTransform({
                                        translate(left = p * size.width)
                                        rotate(18f, Offset(p * size.width, size.height / 2f))
                                    }) {
                                        drawRect(sweepBrush, Offset(-28.dp.toPx(), -size.height),
                                            Size(56.dp.toPx(), size.height * 3), blendMode = BlendMode.SrcAtop)
                                    }
                                }
                            }
                        }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (activeFilter) {
                    // Active-filter safety indicator: the hidden bar must never
                    // hide a non-default filter. Label reopens, × resets.
                    Row(Modifier.weight(1f).padding(start = 8.dp).border(1.dp, SonoraTokens.AccentBorder, CircleShape)
                        .padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(homeFilter, Modifier.weight(1f, fill = false).clickable { scope.launch { reveal.animateTo(1f, spring(0.80f, 380f)) } }
                            .semantics { contentDescription = "Filter $homeFilter active. Tap to open filters" },
                            style = MaterialTheme.typography.labelSmall, color = SonoraTokens.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("×", Modifier.clickable { homeFilter = "All" }.padding(horizontal = 4.dp)
                            .semantics { contentDescription = "Reset filter to All" },
                            style = MaterialTheme.typography.labelMedium, color = SonoraTokens.Accent)
                    }
                }
                if (!activeFilter) Spacer(Modifier.weight(1f))
                Surface(
                    onClick = { onWrapped(pillYear) },
                    interactionSource = pillPresses,
                    shape = CircleShape,
                    color = Color.Transparent,
                    contentColor = Color.White,
                    modifier = Modifier.graphicsLayer { scaleX = pillScale; scaleY = pillScale }
                        .background(
                            com.sonora.ui.theme.SonoraTokens.SurfaceGlassLight.copy(alpha = .52f),
                            CircleShape,
                        )
                        .drawWithCache {
                            val accent = Color(pillTheme.palette[2])
                            val sweepBrush = Brush.sweepGradient(
                                listOf(Color(0xFFE3C57E), Color.Transparent, accent, Color.Transparent, Color(0xFFE3C57E)),
                                center = Offset(size.width / 2, size.height / 2),
                            )
                            onDrawWithContent {
                                drawContent()
                                val inset = .5.dp.toPx()
                                val rectSize = Size(size.width - 2 * inset, size.height - 2 * inset)
                                if (reducedNow) {
                                    drawRoundRect(Color(0xFFE3C57E), topLeft = Offset(inset, inset), size = rectSize, style = Stroke(1.dp.toPx()))
                                } else withTransform({ rotate(borderAngle.value, Offset(size.width / 2, size.height / 2)) }) {
                                    drawRoundRect(sweepBrush, topLeft = Offset(inset, inset), size = rectSize, style = Stroke(1.dp.toPx()))
                                }
                            }
                        }
                        .then(if (BuildConfig.DEBUG) Modifier.pointerInput(Unit) {
                            detectTapGestures(onLongPress = { debugNextYear = !debugNextYear })
                        } else Modifier),
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                        AnimatedContent(pillYear, transitionSpec = {
                            (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 2 }) togetherWith
                                (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 2 })
                        }, label = "replay pill year") { y ->
                            Text(formatReplayPillLabel(y), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif), color = Color.White)
                        }
                        Glyph(Symbol.Play, Modifier.padding(start = 4.dp).size(12.dp).graphicsLayer {
                            translationX = arrowNudge.value * 2.dp.toPx()
                        })
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (updates.release != null) {
                    val updateLabel = androidx.compose.ui.res.stringResource(com.sonora.R.string.upd_title)
                    IconButton({ updates.visible = true }, Modifier.size(40.dp).semantics { contentDescription = updateLabel }) {
                        Box(Modifier.size(32.dp).background(Color(0x19EAC88A), CircleShape)
                            .border(1.dp, Color(0x44EAC88A), CircleShape), contentAlignment = Alignment.Center) {
                            CompositionLocalProvider(LocalContentColor provides Color(0xFFEAC88A)) { Glyph(Symbol.Download, Modifier.size(17.dp)) }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(onProfile, Modifier.size(42.dp)) { ProfileAvatar(profileAvatar, Modifier.size(38.dp)) }
            }
        // Pull-to-reveal slot: height is measured from reveal in the layout
        // phase only, so dragging the pull never recomposes home content.
        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp).layout { measurable, constraints ->
            val h = (40.dp.toPx() * reveal.value).roundToInt().coerceAtLeast(0)
            val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = h))
            layout(placeable.width, h) { placeable.place(0, 0) }
        }) {
            HomeFilterBar(homeFilter, { homeFilter = it }, Modifier.fillMaxWidth().height(40.dp)
                .graphicsLayer { alpha = reveal.value; translationY = (1f - reveal.value) * -8.dp.toPx() })
        }
    LazyColumn(Modifier.weight(1f).nestedScroll(filterScroll), contentPadding = PaddingValues(bottom = LocalDockClearance.current), verticalArrangement = Arrangement.spacedBy(28.dp)) {
        if (homeFilter != "Streaming") item {
            SectionTitle("Top picks for you")
            val picks = rememberLazyListState()
            LazyRow(state = picks, flingBehavior = rememberSnapFlingBehavior(picks, SnapPosition.Start),
                contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                item { FeatureCard("NEW IN YOUR LIBRARY", release?.album ?: stringResource(R.string.start_here),
                    release?.let { listOfNotNull(it.year?.take(4), it.bitDepth?.let { b -> "$b-bit" }, it.artist).joinToString(" · ") } ?: stringResource(R.string.add_device),
                    albumOf(release), Color(0xFF3B3323)) { if (release == null) onAddFolder() else onAlbum(albumKey(release)) } }
                item { FeatureCard("HI-RES SPOTLIGHT", hires?.album ?: "Every detail matters",
                    hires?.let { "${it.formatLabel()} · ${it.artist}" } ?: stringResource(R.string.add_hires), albumOf(hires), Color(0xFF25443F)) { if (hires == null) onAddFolder() else onAlbum(albumKey(hires)) } }
                item { FeatureCard("MOST PLAYED MIX", "On repeat.\nFor a reason.", if (mostPlayed.isEmpty()) stringResource(R.string.favorites_here) else pluralStringResource(R.plurals.repeat_tracks, mostPlayed.size, mostPlayed.size),
                    mostPlayed, Color(0xFF39302A)) { if (mostPlayed.isNotEmpty()) onPlay(mostPlayed) else moodMessage = resources.getString(R.string.mix_help) } }
            }
        }
        // YouTube Music home feed (signed-in only; sections simply do not
        // render with no data, so a signed-out or offline Home is unchanged).
        // Layout follows the shelf's own shape, like the real thing: wide
        // 16:9 cards for videos, a vertical list for songs, square covers
        // for albums/playlists. Playable items play in SONORA's engine;
        // browsable cards open through the shared YTM browse page.
        if (homeFilter == "All") item(key = "local-streaming-divider") {
            HorizontalDivider(Modifier.padding(horizontal = 24.dp), color = Color.White.copy(alpha = .08f))
        }
        if (homeFilter != "Local") ytmSections.forEachIndexed { sectionIndex, section ->
            item(key = "ytm-section:" + section.title) {
                Column(Modifier.padding(horizontal = 24.dp)) {
                    Text(section.title, style = MaterialTheme.typography.titleLarge)
                    if (section.strapline.isNotBlank()) {
                        Text(section.strapline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                val playable = section.items.filter { it.videoId != null }
                val wide = playable.isNotEmpty() && section.items.any { it.isVideo }
                // The first signed-in shelf leads the feed as the reference
                // app's Top Picks do: big portrait cards, cover full-bleed
                // with the words over a bottom gradient.
                val topPicks = sectionIndex == 0
                when {
                    topPicks -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(section.items, key = { "picks:" + (it.videoId ?: it.browseId ?: it.title) + it.title }) { shelfItem ->
                            YtmBigCard(shelfItem, section.strapline) {
                                when {
                                    shelfItem.videoId != null -> onPlayYtmSong(shelfItem.toYtmSong())
                                    shelfItem.browseId != null -> onYtmBrowse(shelfItem.browseId)
                                }
                            }
                        }
                    }
                    wide -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(playable, key = { it.videoId + it.title }) { shelfItem ->
                            YtmWideCard(shelfItem) { onPlayYtmSong(shelfItem.toYtmSong()) }
                        }
                    }
                    playable.isNotEmpty() -> Column(Modifier.padding(horizontal = 24.dp)) {
                        section.items.take(6).forEach { shelfItem ->
                            YtmListRow(
                                item = shelfItem,
                                onTap = {
                                    when {
                                        shelfItem.videoId != null -> onPlayYtmSong(shelfItem.toYtmSong())
                                        shelfItem.browseId != null -> onYtmBrowse(shelfItem.browseId)
                                    }
                                },
                                onEnqueue = { next -> onEnqueueYtm(shelfItem.toYtmSong().toTrack(), next) },
                            )
                        }
                    }
                    else -> LazyRow(
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(section.items, key = { (it.browseId ?: it.title) + it.title }) { shelfItem ->
                            YtmSquareCard(shelfItem) { shelfItem.browseId?.let(onYtmBrowse) }
                        }
                    }
                }
            }
        }
        if (homeFilter != "Local" && (ytmLibrary.liked.isNotEmpty() || ytmLibrary.playlists.isNotEmpty())) {
            item(key = "ytm-library") {
                SectionTitle("Your YouTube Music")
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (ytmLibrary.liked.isNotEmpty()) item(key = "ytm-liked") {
                        // 2x2 mosaic of the liked songs' own covers, like the
                        // reference home's "From your library" cards.
                        val likedTracks = ytmLibrary.liked.take(4).map { it.toTrack() }
                        Column(Modifier.width(156.dp).clickable { onYtmBrowse("FEmusic_liked_songs") }, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))) {
                                if (likedTracks.size < 4) {
                                    CoverArt(likedTracks.firstOrNull(), Modifier.fillMaxSize(), cornerRadius = 0.dp, pixels = 600)
                                } else Column(Modifier.fillMaxSize()) {
                                    repeat(2) { row ->
                                        Row(Modifier.weight(1f)) {
                                            repeat(2) { col ->
                                                CoverArt(likedTracks[row * 2 + col], Modifier.weight(1f).fillMaxHeight(), cornerRadius = 0.dp, pixels = 400)
                                            }
                                        }
                                    }
                                }
                            }
                            Text("Liked songs", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(pluralStringResource(R.plurals.tracks, ytmLibrary.liked.size, ytmLibrary.liked.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(ytmLibrary.playlists, key = { "ytm-playlist:" + (it.browseId ?: it.title) }) { playlist ->
                        YtmLibraryCard(playlist.title, playlist.subtitle, playlist.artworkUrl) {
                            playlist.browseId?.let(onYtmBrowse)
                        }
                    }
                }
            }
        }
        item {
            SectionTitle("Recents")
            if (recent.isEmpty()) Text(stringResource(R.string.history_empty), Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            else {
                // Two tracks per row, like the reference home's Recents: the
                // next page peeks in from the right edge.
                val columns = remember(recent) { recent.chunked(8) }
                val pager = rememberPagerState(pageCount = { columns.size })
                // Vertical cards: square cover + title/artist block. The pager
                // height must fit those rows or they overlap each other.
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cellWidth = (maxWidth - 48.dp - 12.dp) / 2
                    val rowHeight = cellWidth + 60.dp
                    val rows = minOf(4, (recent.size + 1) / 2)
                    HorizontalPager(pager, contentPadding = PaddingValues(horizontal = 24.dp), pageSpacing = 16.dp, modifier = Modifier.fillMaxWidth().height(rowHeight * rows + 8.dp * (rows - 1))) { page ->
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        columns[page].chunked(2).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                pair.forEach { t -> key(t.id) { Box(Modifier.weight(1f)) { RecentRow(t, currentId == t.id, playing, { onTrack(t.id) }, { next -> onEnqueue(t.id, next) }, { onInfo(t) }) } } }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                }
                if (columns.size > 1) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center) { repeat(columns.size) { i -> Box(Modifier.padding(horizontal = 3.dp).size(4.dp).clip(CircleShape).background(if (pager.currentPage == i) Color.White else Color(0xFF45454C))) } }
            }
        }
        if (homeFilter != "Streaming") item {
            var moodExpanded by remember { mutableStateOf(false) }
            Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Find your mood", Modifier.weight(1f).padding(start = 24.dp), style = MaterialTheme.typography.titleLarge)
                TextButton({ moodExpanded = !moodExpanded }) { Text(if (moodExpanded) "Show less" else "Show all") }
            }
            if (moodExpanded) {
                Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    LocalMoods.chunked(3).forEach { rowMoods ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            rowMoods.forEach { mood ->
                                val matches = remember(library.tracks, library.playlists, library.playlistTracks, library.favorites, library.history, mood) { moodTracks(library, mood) }
                                MoodTile(mood, matches.size) {
                                    if (matches.isEmpty()) moodMessage = resources.getString(R.string.mood_help, mood.name) else onPlay(matches)
                                }
                            }
                        }
                    }
                }
            } else {
                LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(LocalMoods, key = { it.name }) { mood ->
                        val matches = remember(library.tracks, library.playlists, library.playlistTracks, library.favorites, library.history, mood) { moodTracks(library, mood) }
                        MoodTile(mood, matches.size) {
                            if (matches.isEmpty()) moodMessage = resources.getString(R.string.mood_help, mood.name) else onPlay(matches)
                        }
                    }
                }
            }
        }
        if (homeFilter != "Streaming") item {
            Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Albums & singles", Modifier.weight(1f).padding(start = 24.dp), style = MaterialTheme.typography.titleLarge)
                TextButton(onAlbums) { Text("Show all") }
            }
            if (albums.isEmpty()) TextButton(onAddFolder, Modifier.padding(horizontal = 16.dp)) { Text(stringResource(R.string.first_folder)) }
            LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(albums, key = { albumKey(it.first()) }) { album ->
                    AlbumCard(album, Modifier.width(156.dp)) { onAlbum(albumKey(album.first())) }

                }
            }
        }
    }
    }
    moodMessage?.let { message -> AlertDialog(onDismissRequest = { moodMessage = null }, title = { Text("Your local collection") }, text = { Text(message) }, confirmButton = { TextButton({ moodMessage = null }) { Text("Done") } }) }
}

@Composable private fun SectionTitle(title: String) { Text(title, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 14.dp), style = MaterialTheme.typography.titleLarge) }

/** Glass capsule filter bar with a sliding champagne-gold active pill (no checkmarks). */
@Composable
private fun HomeFilterBar(selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val labels = listOf("All", "Local", "Streaming")
    val selIndex = labels.indexOf(selected).coerceAtLeast(0)
    val reduced = LocalReducedEffects.current
    val pillPos by animateFloatAsState(
        targetValue = selIndex.toFloat(),
        animationSpec = if (reduced) tween(120) else SonoraMotion.springSpatial(),
        label = "home filter pill",
    )
    BoxWithConstraints(
        modifier.clip(CircleShape)
            .background(SonoraTokens.SurfaceGlassLight.copy(alpha = .52f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = .10f), CircleShape),
    ) {
        val segW = maxWidth / 3
        Box(
            Modifier.fillMaxHeight().width(segW)
                .offset { androidx.compose.ui.unit.IntOffset((pillPos * segW.roundToPx()).roundToInt(), 0) }
                .padding(vertical = 3.dp),
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(SonoraTokens.AccentContainer, CircleShape)
                    .border(SonoraTokens.AccentBorderWidth, SonoraTokens.AccentBorder, CircleShape),
            )
        }
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { index, label ->
                val active = selected == label
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .clickable { onSelect(label) }
                        .semantics { role = Role.Tab; this.selected = active; contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
                        color = if (active) SonoraTokens.Accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable private fun FeatureCard(eyebrow: String, title: String, subtitle: String, tracks: List<Track>, tint: Color, onClick: () -> Unit) {
    val cover = remember(tracks) { if (tracks.isEmpty()) null else tracks.albumCover() }
    Surface(onClick = onClick, modifier = Modifier.width(220.dp).height(280.dp), shape = RoundedCornerShape(16.dp), color = tint) {
        Box {
            CoverArt(cover, Modifier.fillMaxSize(), cornerRadius = 0.dp)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .38f to Color.Transparent, .72f to Color.Black.copy(alpha = .65f), 1f to Color.Black.copy(alpha = .92f))))
            AlbumHiResMark(tracks, Modifier.align(Alignment.TopStart).padding(10.dp))
            Column(Modifier.align(Alignment.BottomStart).padding(20.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(eyebrow, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .8f))
                Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis, color = Color.White)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = .75f))
            }
        }
    }
}

@Composable private fun RecentRow(track: Track, active: Boolean, playing: Boolean, onPlay: () -> Unit, onEnqueue: (Boolean) -> Unit, onInfo: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    // Vertical card for the two-column Recents grid: cover on top with the
    // source pill and menu overlaid, title/artist below. (A horizontal row
    // here squeezed the text column to a few pixels in a half-width cell.)
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = onPlay, onLongClick = { menu = true })) {
        Box {
            CoverArt(track, Modifier.fillMaxWidth().aspectRatio(1f), cornerRadius = 12.dp, pixels = 400)
            Box(Modifier.align(Alignment.BottomStart).padding(8.dp)) { SourcePill(sourceLabel(track)) }
            Box(Modifier.align(Alignment.TopEnd)) {
                SymbolButton(Symbol.More, "Options for ${track.title}", { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Play Next") }, onClick = { onEnqueue(true); menu = false })
                    DropdownMenuItem(text = { Text("Add to Queue") }, onClick = { onEnqueue(false); menu = false })
                    DropdownMenuItem(text = { Text("View Signal Info") }, onClick = { onInfo(); menu = false })
                }
            }
            if (active && playing) {
                Text(
                    "♪", Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        Text(
            track.title,
            Modifier.padding(top = 8.dp),
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
        )
        Text(
            track.artist,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun sourceLabel(track: Track): String = when {
    track.id.startsWith("ytm:") || track.uri.startsWith("ytm:") -> "YTM"
    track.id.startsWith("qobuz:") || track.uri.startsWith("qobuz:") -> "QOBUZ"
    track.id.startsWith("addon:") || track.uri.startsWith("addon:") -> "ADDON"
    track.id.startsWith("drive:") || track.uri.startsWith("drive:") -> "DRIVE"
    else -> "LOCAL"
}

private fun YtmShelfItem.toYtmSong(): YtmSong = YtmSong(
    videoId = checkNotNull(videoId), title = title,
    artist = YtmParser.artistFromSubtitle(subtitle),
    artworkUrl = artworkUrl, isVideo = isVideo,
)

private fun YtmShelfItem.coverTrack(): Track =
    toTrack() ?: Track("", "", title, subtitle, "", 0, null, artworkUrl)

/** Big portrait card for the lead signed-in shelf: cover full-bleed, words over a bottom gradient. */
@Composable private fun YtmBigCard(item: YtmShelfItem, strapline: String, onClick: () -> Unit) {
    val artist = YtmParser.artistFromSubtitle(item.subtitle)
    val eyebrow = strapline.ifBlank { artist.takeIf { it.isNotBlank() && it != item.subtitle } }.orEmpty()
    Surface(onClick = onClick, modifier = Modifier.width(220.dp).height(300.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Box(Modifier.fillMaxSize()) {
            CoverArt(item.coverTrack(), Modifier.fillMaxSize(), cornerRadius = 0.dp, pixels = 800)
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().height(150.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .82f)))),
            )
            Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                if (eyebrow.isNotBlank()) {
                    Text(eyebrow, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .75f))
                }
                Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = Color.White)
                if (item.subtitle.isNotBlank() && item.subtitle != eyebrow) {
                    Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .75f))
                }
            }
        }
    }
}

/** Wide 16:9 card for a music video shelf item, title and views below. */
@Composable private fun YtmWideCard(item: YtmShelfItem, onClick: () -> Unit) {
    Column(Modifier.width(280.dp).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        CoverArt(item.coverTrack(), Modifier.width(280.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)), cornerRadius = 0.dp, pixels = 800)
        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (item.subtitle.isNotBlank()) {
            Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One vertical song/video row: widescreen thumb for videos, square cover for songs. */
@Composable private fun YtmListRow(item: YtmShelfItem, onTap: () -> Unit, onEnqueue: (Boolean) -> Unit) {
    var menu by remember(item.videoId, item.browseId, item.title) { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onTap).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (item.isVideo) {
            CoverArt(item.coverTrack(), Modifier.width(112.dp).height(63.dp).clip(RoundedCornerShape(10.dp)), cornerRadius = 0.dp, pixels = 480)
        } else {
            CoverArt(item.coverTrack(), Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)), cornerRadius = 0.dp, pixels = 320)
        }
        Column(Modifier.weight(1f)) {
            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(
                if (item.videoId != null) YtmParser.artistFromSubtitle(item.subtitle) else item.subtitle,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.videoId != null) {
            Box {
                SymbolButton(Symbol.More, "More options for ${item.title}", { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Play next") }, onClick = { onEnqueue(true); menu = false })
                    DropdownMenuItem(text = { Text("Add to queue") }, onClick = { onEnqueue(false); menu = false })
                    DropdownMenuItem(text = { Text("Download for offline") }, onClick = {
                        com.sonora.data.YtmDownloadWorker.enqueue(context, item.toYtmSong().toTrack())
                        android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
                        menu = false
                    })
                }
            }
        }
    }
}

/** Square cover card for an album/playlist/artist browse item, labels below. */
@Composable private fun YtmSquareCard(item: YtmShelfItem, onClick: () -> Unit) {
    Column(Modifier.width(156.dp).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        CoverArt(item.coverTrack(), Modifier.size(156.dp).clip(RoundedCornerShape(12.dp)), cornerRadius = 0.dp, pixels = 600)
        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (item.subtitle.isNotBlank()) {
            Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun YtmLibraryCard(title: String, subtitle: String, artworkUrl: String?, onClick: () -> Unit) {
    val coverTrack = remember(title, artworkUrl) { Track("", "", title, subtitle, "", 0, null, artworkUrl) }
    Surface(onClick = onClick, modifier = Modifier.width(156.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column {
            CoverArt(coverTrack, Modifier.width(156.dp).height(156.dp), cornerRadius = 16.dp, pixels = 600)
            Column(Modifier.padding(10.dp)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                if (subtitle.isNotBlank()) Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Coloured mood tile with its label below the artwork, like the reference home. */
@Composable private fun MoodTile(mood: LocalMood, matchCount: Int, onClick: () -> Unit) {
    Column(Modifier.width(140.dp).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(color = Color(mood.color), shape = RoundedCornerShape(22.dp), modifier = Modifier.size(140.dp)) {
            Box(Modifier.padding(16.dp)) { MoodArt(mood.name, Modifier.size(45.dp)) }
        }
        Column {
            Text(mood.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (matchCount > 0) pluralStringResource(R.plurals.tracks, matchCount, matchCount) else mood.description,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable private fun MoodArt(name: String, modifier: Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(2.dp.toPx()); val c = Color.White.copy(alpha = .9f); val w = size.width; val h = size.height
        when (name) {
            "Energy" -> drawPath(Path().apply { moveTo(w*.55f, 0f); lineTo(w*.18f, h*.58f); lineTo(w*.48f, h*.58f); lineTo(w*.4f, h); lineTo(w*.84f, h*.35f); lineTo(w*.55f, h*.35f); close() }, c, style = stroke)
            "Relax" -> repeat(3) { i -> drawArc(c, 0f, 180f, false, Offset(w*.05f, h*(.05f+i*.22f)), androidx.compose.ui.geometry.Size(w*.9f, h*.48f), style = stroke) }
            "Chill" -> { drawCircle(c, w*.26f, Offset(w*.5f,h*.45f), style = stroke); drawLine(c, Offset(w*.12f,h*.8f), Offset(w*.88f,h*.8f), 2.dp.toPx()) }
            else -> { drawArc(c, 45f, 270f, false, Offset(w*.12f,h*.08f), androidx.compose.ui.geometry.Size(w*.7f,h*.78f), style = stroke); drawCircle(c,w*.045f,Offset(w*.8f,h*.18f)); drawCircle(c,w*.025f,Offset(w*.95f,h*.45f)) }
        }
    }
}
