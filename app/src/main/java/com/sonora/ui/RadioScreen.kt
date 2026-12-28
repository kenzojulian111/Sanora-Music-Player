package com.sonora.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.R
import com.sonora.data.Track
import com.sonora.player.*
import com.sonora.ui.library.DetailScreen
import com.sonora.ui.library.DetailTrackRow
import com.sonora.ui.library.rememberDetailCover
import com.sonora.ui.profile.ProfileTrigger
import com.sonora.ui.glass.SonoraLiquidGlassSurface
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.theme.*
import com.sonora.ytm.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged

private val labels = listOf(R.string.radio_super, R.string.radio_discover, R.string.radio_release,
    R.string.radio_replay, R.string.radio_archive, R.string.radio_liked)
private val moods = listOf(R.string.radio_romantic, R.string.radio_sleep, R.string.radio_sad, R.string.radio_workout,
    R.string.radio_focus, R.string.radio_party, R.string.radio_energy, R.string.radio_feel, R.string.radio_chill)
private val washes = listOf(0xFFAC916E, 0xFF697EB0, 0xFFB57485, 0xFF95608A, 0xFF408581, 0xFF815FAD,
    0xFFC68354, 0xFF937853, 0xFF557F9B).map { Color(it) }
private val cardShape = RoundedCornerShape(19.dp)
private val rim = Brush.linearGradient(listOf(Color.White.copy(.36f), Color.White.copy(.08f), ActiveChampagne.copy(.23f)))

@Composable private fun Mix.name() = slot?.let { stringResource(labels[it.ordinal]) } ?: title

@Composable internal fun RadioScreen(
    repo: RadioRepository, account: String?, library: LibraryState, ytm: YtmLibraryUiState,
    avatar: String?, profile: (Rect?) -> Unit, login: () -> Unit,
    current: String?, playing: Boolean, queue: List<Track>, play: (List<Track>, Boolean) -> Unit,
    playFrom: (List<Track>, String) -> Unit, detail: Mix?, open: (Mix) -> Unit, back: () -> Unit, sync: () -> Unit,
) {
    val page by repo.page.collectAsStateWithLifecycle()
    val state = page.takeIf { it.account == account } ?: RadioPage(account)
    val remote = account != null && !state.offline
    val local by produceState<Map<MixSlot, Mix>>(emptyMap(), library.history, library.tracks, library.favorites) {
        value = withContext(Dispatchers.Default) { localRadio(library) }
    }
    val likes = ytm.liked.takeIf { ytm.accountKey == account }.orEmpty()
    if (detail != null) {
        RadioDetail(repo, account, detail, likes, current, play, playFrom, back)
        return
    }
    val feed = remember(state.feed, ytm.playlists, likes, remote) {
        if (!remote) emptyList() else buildList {
            addAll(state.feed.mixes)
            ytm.playlists.forEach { card ->
                val id = card.browseId ?: return@forEach
                matchMix(Mix(card.title, card.subtitle, card.artworkUrl, RadioBrowse(id)))?.let(::add)
            }
            // Only expose the reserved liked playlist after this account supplied tracks.
            if (likes.isNotEmpty()) add(Mix("", slot = MixSlot.Liked, browse = RadioBrowse("VLLM")))
        }.distinctBy { it.key }
    }
    val grid = remember(remote, feed, local) { radioGrid(remote, feed, local) }
    val personal = remember(feed) { orderedMixes(feed, null) }
    val shelves = remember(feed) { Mood.entries.associateWith { orderedMixes(feed, it) } }
    val scroll = rememberLazyListState()
    var revision by remember(account) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val toast = remember { SnackbarHostState() }
    val failed = stringResource(R.string.radio_failed)
    var busy by remember(account) { mutableStateOf<String?>(null) }
    var job by remember(account) { mutableStateOf<Job?>(null) }
    DisposableEffect(account) { onDispose { job?.cancel() } }
    val source by repo.lastMix.collectAsStateWithLifecycle()
    val active = remember(source, playing, current, queue) {
        source?.takeIf { (_, ids) -> playing && current in ids && queue.size >= ids.size &&
            queue.take(ids.size).all { it.id in ids } }?.first
    }
    fun start(mix: Mix) {
        job?.cancel()
        job = scope.launch {
            busy = mix.key
            val tracks = repo.tracks(account, mix)
            ensureActive()
            busy = null
            if (tracks.isEmpty()) toast.showSnackbar(failed) else {
                repo.markPlayed(mix, tracks)
                play(tracks, false)
            }
        }
    }
    fun refresh() { revision++; sync() }
    LaunchedEffect(account, revision) { repo.open(account, revision > 0) }
    // A short or empty category must not turn the first layout into nine requests.
    LaunchedEffect(account, state.loadedAt) {
        val key = account ?: return@LaunchedEffect
        if (state.loadedAt == 0L) return@LaunchedEffect
        val initial = nextMoods(state.pending, state.pending.size == state.feed.endpoints.values.distinct().size, false)
        repo.load(key, initial)
        snapshotFlow {
            val info = scroll.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val near = last >= info.totalItemsCount - 2 && scroll.canScrollBackward
            near to (if (near) last else -1)
        }.distinctUntilChanged().collect { (near, _) ->
            val batch = nextMoods(repo.page.value.pending, false, near)
            if (batch.isNotEmpty()) repo.load(key, batch)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column {
            // The shell applies statusBarsPadding once before composing its destinations.
            Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xFF14151B), Color.Black)))
                .padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.radio_title), Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge,
                    color = Color.White, fontWeight = FontWeight.Bold)
                if (account != null) SymbolButton(Symbol.Refresh, stringResource(R.string.radio_refresh), ::refresh, !state.loading)
                ProfileTrigger(avatar, 38.dp, profile, Modifier.size(46.dp))
            }
            if (state.loading || busy != null) LoadingWash()
            LazyColumn(Modifier.weight(1f), state = scroll,
                contentPadding = PaddingValues(top = 8.dp, bottom = LocalDockClearance.current + 16.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)) {
                item("quick") {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MixSlot.entries.chunked(3).forEach { slots ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                slots.forEach { slot ->
                                    val mix = grid[slot]
                                    val label = stringResource(labels[slot.ordinal])
                                    val status = stringResource(when {
                                        mix?.local?.isNotEmpty() == true -> R.string.radio_local
                                        mix != null -> R.string.radio_ytm
                                        account == null -> R.string.radio_login
                                        state.loading -> R.string.radio_loading
                                        state.offline -> R.string.radio_offline
                                        else -> R.string.radio_unavailable
                                    })
                                    MixBox(Modifier.weight(1f), slot.ordinal, label + ", " + status, mix != null || account == null,
                                        { if (mix != null) open(mix) else login() }) {
                                        Column(Modifier.fillMaxSize().padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center) {
                                            RadioWave(mix != null && active == mix.key)
                                            Spacer(Modifier.height(4.dp))
                                            Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 14.sp,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                                            Text(status, color = Color.White.copy(.81f), fontSize = 10.sp, lineHeight = 13.sp,
                                                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!remote) item("status") {
                    FilledTonalButton(if (account == null) login else ::refresh, Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                        Text(stringResource(if (account == null) R.string.radio_signin else R.string.radio_retry))
                    }
                }
                if (personal.isNotEmpty()) item("mine") { RadioShelf(stringResource(R.string.radio_mine), personal, open, ::start) }
                else if (state.loading) item("loading") { LoadingWash(true) }
                else if (remote) item("empty") { Text(stringResource(R.string.radio_empty), Modifier.padding(horizontal = 18.dp), color = Color.LightGray) }
                if (remote) Mood.entries.forEach { mood ->
                    val cards = shelves.getValue(mood)
                    if (cards.isNotEmpty()) item(mood.name) { RadioShelf(stringResource(moods[mood.ordinal]), cards, open, ::start) }
                }
                if (remote && (state.pending.isNotEmpty() || state.errors.isNotEmpty())) item("more") {
                    val retry = state.pending.isEmpty()
                    TextButton({ scope.launch { repo.load(account, if (retry) state.errors.toList() else state.pending) } },
                        Modifier.fillMaxWidth(), enabled = state.fetching.isEmpty()) {
                        Text(stringResource(when {
                            state.fetching.isNotEmpty() -> R.string.radio_loading
                            retry -> R.string.radio_retry
                            else -> R.string.radio_more
                        }))
                    }
                }
            }
        }
        SnackbarHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalDockClearance.current))
    }
}

@Composable private fun RadioDetail(repo: RadioRepository, key: String?, mix: Mix, likes: List<YtmSong>, current: String?,
    play: (List<Track>, Boolean) -> Unit, playFrom: (List<Track>, String) -> Unit, back: () -> Unit) {
    var reload by remember { mutableIntStateOf(0) }
    val loaded by produceState<List<Track>?>(null, mix, key, reload, likes) {
        value = null
        value = if (reload == 0 && mix.key == "LM" && likes.isNotEmpty()) likes.map { it.toTrack() }
            else repo.tracks(key, mix, force = reload > 0)
    }
    val tracks = loaded.orEmpty()
    val image = rememberDetailCover(mix.image, tracks, collage = true)
    val provider = stringResource(if (mix.local.isEmpty()) R.string.radio_ytm else R.string.radio_local)
    DetailScreen(mix.name(), image, listOf(provider, mix.subtitle).filter { it.isNotBlank() }, tracks.isNotEmpty(), back,
        { repo.markPlayed(mix, tracks); play(tracks, false) }, { repo.markPlayed(mix, tracks); play(tracks, true) }, toolbar = {
            if (mix.local.isEmpty()) SymbolButton(Symbol.Refresh, stringResource(R.string.radio_refresh), { reload++ }, loaded != null)
        }, status = {
            if (loaded == null) LoadingWash()
            else if (tracks.isEmpty()) TextButton({ reload++ }) { Text(stringResource(R.string.radio_retry)) }
        }) {
        itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
            DetailTrackRow(Modifier, track, current == track.id, { repo.markPlayed(mix, tracks); playFrom(tracks, track.id) },
                { CoverArt(track, Modifier.fillMaxSize(), pixels = 128) }, { Text((index + 1).toString()) })
        }
    }
}

@Composable private fun MixBox(modifier: Modifier, tone: Int, description: String, enabled: Boolean = true,
    click: () -> Unit, body: @Composable BoxScope.() -> Unit) {
    val presses = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val wash = remember(tone) {
        val base = washes[tone]
        Brush.linearGradient(listOf(base, lerp(base, Color(0xFF18151F), .52f), Color(0xFF14151B), base.copy(.7f)))
    }
    Box(modifier.aspectRatio(1f).sonoraPressScale(presses, .96f).graphicsLayer { alpha = if (enabled) 1f else .58f }
        .clip(cardShape).background(wash).border(1.dp, rim, cardShape).semantics { contentDescription = description }
        .then(if (enabled) Modifier.clickable(presses, ripple(), role = Role.Button) {
            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); click()
        } else Modifier.semantics { disabled() }), content = body)
}

@Composable private fun RadioWave(active: Boolean) {
    val wave = if (rememberLoopEnabled(active)) rememberInfiniteTransition(label = "radio") else null
    val phase = wave?.animateFloat(.58f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "wave")
    Row(Modifier.height(26.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i -> Spacer(Modifier.size(4.dp, if (i == 1) 24.dp else 14.dp)
            .graphicsLayer { scaleY = phase?.value ?: 1f }.background(if (active) ActiveChampagne else Color.White.copy(.89f), CircleShape)) }
    }
}

@Composable private fun RadioShelf(title: String, cards: List<Mix>, open: (Mix) -> Unit, play: (Mix) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.padding(horizontal = 18.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(cards, key = { it.key }) { card ->
                Column(Modifier.width(216.dp)) {
                    val bitmap = rememberCoverBitmap(card.image?.let { Track("", "", card.title, "", "", 0, null, it) }, 460)
                    MixBox(Modifier.fillMaxWidth(), card.mood?.ordinal ?: 1, card.title, click = { open(card) }) {
                        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        else Box(Modifier.align(Alignment.Center).graphicsLayer { scaleX = 1.8f; scaleY = 1.8f }) { RadioWave(false) }
                        val label = stringResource(R.string.radio_play, card.title)
                        IconButton({ play(card) }, Modifier.padding(6.dp).size(48.dp).semantics { contentDescription = label }) {
                            SonoraLiquidGlassSurface(Modifier.size(38.dp), tier = LiquidGlassTier.LENS, backdrop = null) {
                                Glyph(Symbol.Play, Modifier.size(17.dp).align(Alignment.Center))
                            }
                        }
                    }
                    Text(card.title, Modifier.padding(top = 8.dp), fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1,
                        softWrap = false, overflow = TextOverflow.Ellipsis)
                    if (card.subtitle.isNotBlank()) Text(card.subtitle, color = Color.White.copy(.72f), maxLines = 1,
                        style = MaterialTheme.typography.bodySmall, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable private fun LoadingWash(card: Boolean = false) {
    val shimmer = if (rememberLoopEnabled(true)) rememberInfiniteTransition(label = "loading") else null
    val alpha = shimmer?.animateFloat(.35f, .85f, infiniteRepeatable(tween(540), RepeatMode.Reverse), label = "shine")
    Spacer(Modifier.padding(horizontal = 16.dp).width(if (card) 216.dp else 320.dp).height(if (card) 216.dp else 3.dp)
        .graphicsLayer { this.alpha = alpha?.value ?: .6f }.background(rim, cardShape))
}
