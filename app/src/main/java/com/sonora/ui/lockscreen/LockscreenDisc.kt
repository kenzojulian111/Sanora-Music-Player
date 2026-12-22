package com.sonora.ui.lockscreen

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sonora.playback.PlaybackState
import com.sonora.ui.CoverBitmap
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.components.liquidGlass
import com.sonora.ui.components.PictureDisc
import com.sonora.ui.panelEasing
import com.sonora.ui.theme.LocalReducedEffects
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * The reference lockscreen: track heading on top, a vertical control rail on
 * the left, a huge record bleeding off the right edge, lyrics and the archive
 * credit at the bottom. Every colour comes from the artwork palette.
 */
@Composable
internal fun DiscLockscreen(
    playback: PlaybackState,
    cover: Bitmap?,
    palette: LockscreenPalette,
    lyrics: String?,
    archiveName: String,
    progress: () -> Float,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onRepeat: () -> Unit,
    onFavorite: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    var liked by remember { mutableStateOf(false) }
    var lyricsOpen by remember { mutableStateOf(false) }
    val reduced = LocalReducedEffects.current
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The record intentionally fills the right side, matching the
            // reference's oversized crop.
            val disc = minOf(maxWidth * 1.1f, maxHeight * .62f)
            PictureDisc(
                cover = cover,
                playing = playback.playing,
                progress = progress,
                diameterDp = disc,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    // Let the record bleed past the right edge while keeping its
                    // artwork face visible beside the control rail.
                    .offset(x = disc * .33f, y = 0.dp),
            )
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 30.dp, vertical = 16.dp),
        ) {
            LockHeading(
                playback = playback,
                palette = palette,
                lyrics = lyrics,
                position = { (progress() * playback.durationMs).toLong() },
            )
            Spacer(Modifier.weight(1f))
            LockBottomBar(
                palette = palette,
                hasLyrics = !lyrics.isNullOrBlank(),
                onLyrics = { lyricsOpen = true },
                archiveName = archiveName,
            )
        }
        // Keep the three-line synced lyric preview below the record as in the
        // lockscreen design; the heading above shows the current line too.
        DiscLyrics(
            lyrics = lyrics,
            palette = palette,
            fraction = progress,
            durationMs = playback.durationMs,
            modifier = Modifier.align(Alignment.TopCenter)
                .offset(y = maxHeight * .5f + disc / 2),
        )
        ControlRail(
            palette = palette,
            playing = playback.playing,
            repeatMode = playback.repeatMode,
            liked = liked,
            onRepeat = onRepeat,
            onPrevious = onPrevious,
            onToggle = onToggle,
            onNext = onNext,
            onFavorite = { liked = !liked; onFavorite() },
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 30.dp),
        )
        AnimatedVisibility(
            visible = lyricsOpen && !lyrics.isNullOrBlank(),
            // Same motion as the player's lyric page transition.
            enter = if (reduced) fadeIn(tween(100))
                else fadeIn(tween(180, 40)) + slideInVertically(tween(280, easing = panelEasing)) { it / 3 },
            exit = if (reduced) fadeOut(tween(80))
                else fadeOut(tween(140)) + slideOutVertically(tween(180, easing = panelEasing)) { -it / 3 },
        ) {
            LockLyricsSheet(
                lyrics = lyrics.orEmpty(),
                palette = palette,
                position = { (progress() * playback.durationMs).toLong() },
                durationMs = playback.durationMs,
                onSeek = onSeek,
            ) { lyricsOpen = false }
        }
    }
}

/** The first non-empty lyric, with LRC timestamps and metadata tags stripped. */
internal fun firstLyricLine(lyrics: String?): String? = lyrics?.lineSequence()
    ?.map { line -> line.replace(Regex("""^\[[^\]]+\]"""), "").trim() }
    ?.firstOrNull { it.isNotBlank() }

@Composable
private fun LockHeading(
    playback: PlaybackState,
    palette: LockscreenPalette,
    lyrics: String?,
    position: () -> Long,
) {
    val lines = remember(lyrics) { com.sonora.data.LrcParser.parse(lyrics.orEmpty()).filter { it.text.isNotBlank() } }
    val active by remember(lines) {
        derivedStateOf {
            if (lines.isEmpty()) -1
            else com.sonora.data.LrcParser.activeIndex(lines, position()).coerceAtLeast(0)
        }
    }
    val activeLine = lines.getOrNull(active)
    val lyric = activeLine?.text ?: remember(lyrics) { firstLyricLine(lyrics) }.orEmpty()
    val reduced = LocalReducedEffects.current
    Column(Modifier.fillMaxWidth()) {
        // Reference layout: "TITLE –" huge, artist smaller, both in the
        // artwork accent; the lyric line below in plain text colour.
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = palette.accent, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)) {
                    append(playback.title.uppercase())
                }
                withStyle(SpanStyle(color = palette.accent.copy(alpha = .9f), fontSize = 20.sp, fontWeight = FontWeight.Bold)) {
                    append(" – ")
                }
                withStyle(SpanStyle(color = palette.accent.copy(alpha = .92f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)) {
                    append(playback.artist.uppercase())
                }
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (lyric.isNotBlank()) androidx.compose.animation.AnimatedContent(
            targetState = lyric,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).clipToBounds(),
            transitionSpec = {
                if (reduced) fadeIn(tween(100)) togetherWith fadeOut(tween(80))
                else (fadeIn(tween(180, 30)) + slideInVertically(tween(340, easing = panelEasing)) { it / 2 }) togetherWith
                    (fadeOut(tween(130)) + slideOutVertically(tween(260, easing = panelEasing)) { -it / 2 })
            },
            label = "lockscreen synced lyric",
        ) { displayed ->
            val line = activeLine?.takeIf { it.text == displayed }
            val sung by androidx.compose.animation.core.animateFloatAsState(
                targetValue = line?.takeIf { it.marks.isNotEmpty() }?.sungOffset(position()) ?: 0f,
                animationSpec = tween(100),
                label = "lockscreen word sync",
            )
            val annotated = buildAnnotatedString {
                if (line?.marks.isNullOrEmpty()) {
                    withStyle(SpanStyle(color = palette.text.copy(alpha = .82f))) { append(displayed) }
                } else {
                    val cut = sung.toInt().coerceIn(0, displayed.length)
                    withStyle(SpanStyle(color = palette.accent, fontWeight = FontWeight.SemiBold)) { append(displayed.take(cut)) }
                    withStyle(SpanStyle(color = palette.text.copy(alpha = .82f))) { append(displayed.drop(cut)) }
                }
            }
            Text(
                annotated,
                fontSize = 14.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Up to three synced lyric lines under the record, the active one lit. */
@Composable
private fun DiscLyrics(lyrics: String?, palette: LockscreenPalette, fraction: () -> Float, durationMs: Long, modifier: Modifier = Modifier) {
    if (lyrics.isNullOrBlank()) return
    val lines = remember(lyrics) { com.sonora.data.LrcParser.parse(lyrics).filter { it.text.isNotBlank() } }
    if (lines.isEmpty()) return
    val active by remember(lines, durationMs) {
        derivedStateOf {
            val position = (fraction() * durationMs).toLong()
            lines.indexOfLast { it.timeMs <= position }.coerceAtLeast(0)
        }
    }
    val reduced = LocalReducedEffects.current
    // Same lyric transition as the Now Playing preview: fade plus a short
    // vertical slide, with the outgoing line blurred where supported.
    val transition: androidx.compose.animation.AnimatedContentTransitionScope<String>.() -> androidx.compose.animation.ContentTransform = {
        if (reduced) fadeIn(tween(100)) togetherWith fadeOut(tween(80))
        else (fadeIn(tween(180, 40)) + slideInVertically(tween(280, easing = panelEasing)) { it / 3 }) togetherWith
            (fadeOut(tween(140)) + slideOutVertically(tween(180, easing = panelEasing)) { -it / 3 })
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        LyricSlot(lines.getOrNull(active - 1)?.text.orEmpty(), palette.secondary.copy(alpha = .55f),
            11.sp, FontWeight.Normal, reduced, transition)
        LyricSlot(lines[active].text, palette.text, 15.sp, FontWeight.Bold, reduced, transition,
            Modifier.padding(vertical = 2.dp))
        LyricSlot(lines.getOrNull(active + 1)?.text.orEmpty(), palette.secondary.copy(alpha = .55f),
            11.sp, FontWeight.Normal, reduced, transition)
    }
}

@Composable
private fun LyricSlot(
    text: String,
    color: Color,
    size: androidx.compose.ui.unit.TextUnit,
    weight: FontWeight,
    reduced: Boolean,
    transitionSpec: androidx.compose.animation.AnimatedContentTransitionScope<String>.() -> androidx.compose.animation.ContentTransform,
    modifier: Modifier = Modifier,
) {
    val current = text
    androidx.compose.animation.AnimatedContent(
        current,
        modifier.fillMaxWidth().clipToBounds(),
        transitionSpec = transitionSpec,
        label = "lock lyric",
    ) { line ->
        Text(
            line,
            color = color,
            fontSize = size,
            fontWeight = weight,
            maxLines = if (size.value > 14f) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().then(
                if (reduced || line == current) Modifier else Modifier.blur(2.4.dp),
            ),
        )
    }
}

@Composable
private fun LockDisc(
    cover: Bitmap?,
    playing: Boolean,
    progress: () -> Float,
    palette: LockscreenPalette,
    artist: String,
    album: String,
    trackId: String? = null,
    modifier: Modifier = Modifier,
) {
    // The record turns while playing; everything with text stays upright.
    var angle by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reduced = LocalReducedEffects.current
    val speed = animateFloatAsState(if (playing) 1f else 0f,
        if (reduced) tween(0) else spring(dampingRatio = 0.72f, stiffness = 260f), label = "lockscreen platter speed")
    val impulse = remember { Animatable(1f) }
    var impulsePrevId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(playing, lifecycle, reduced, trackId) {
        if (impulsePrevId != trackId) {
            if (playing && !reduced) {
                launch {
                    impulse.animateTo(1.28f, tween(90, easing = FastOutLinearInEasing))
                    delay(420)
                    impulse.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 180f))
                }
            }
            impulsePrevId = trackId
        }
    }
    LaunchedEffect(playing, lifecycle, reduced) {
        if (!playing) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                val dt = (now - previous) / 1_000_000_000f
                val step = 45f * dt * speed.value * impulse.value
                angle = (angle + step) % 360f
                previous = now
            }
        }
    }
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2
            val center = Offset(size.width / 2, size.height / 2)
            // Soft cast shadow so the record sits above the backdrop.
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color.Black.copy(alpha = .50f), Color.Transparent),
                    center = center + Offset(0f, radius * .09f),
                    radius = radius * 1.10f,
                ),
                radius = radius * 1.10f,
                center = center + Offset(0f, radius * .09f),
            )
            // The reference uses a near-black record with a thin accent rim;
            // album metadata lives on the small center label, not a large
            // artwork disc that makes the record look like a donut.
            val vinyl = if (palette.light) Color(0xFF34343A) else Color(0xFF12090B)
            val groove = if (palette.light) Color.White else Color(0xFF7A3531)
            drawCircle(palette.middle, radius = radius, center = center)
            drawCircle(palette.accent.copy(alpha = .38f), radius = radius * .965f, center = center)
            drawCircle(palette.accent, radius = radius * .925f, center = center)
            drawCircle(vinyl, radius = radius * .916f, center = center)
            // Alternating concentric grooves make the surface read as vinyl.
            for (g in 1..20) {
                drawCircle(
                    groove.copy(alpha = if (g % 2 == 0) .16f else .07f),
                    radius = radius * (.19f + g * .035f), center = center,
                    style = Stroke(width = if (g % 4 == 0) 2.dp.toPx() else 1.dp.toPx()),
                )
            }
            drawCircle(Color.White.copy(alpha = .05f), radius = radius * .91f, center = center, style = Stroke(1.dp.toPx()))
            drawArc(Color.White.copy(alpha = .18f), 195f, 48f, false,
                topLeft = Offset(center.x - radius * .90f, center.y - radius * .90f),
                size = Size(radius * 1.8f, radius * 1.8f),
                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            // Center spindle hole; the label itself carries changing metadata.
            drawCircle(vinyl, radius = radius * .022f, center = center)
            // Thin progress arc hugging the outer edge.
            val fraction = progress().coerceIn(0f, 1f)
            if (fraction > 0f) drawArc(
                color = (if (palette.light) palette.accent else Color.White).copy(alpha = .92f),
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                topLeft = Offset(center.x - radius * .97f, center.y - radius * .97f),
                size = Size(radius * 1.94f, radius * 1.94f),
                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        // Small center label uses the album artwork and follows the rotating
        // record; crossfade replaces it as soon as the track changes.
        Crossfade(
            targetState = cover,
            animationSpec = tween(if (reduced) 0 else 360),
            modifier = Modifier.fillMaxSize(),
            label = "lockscreen record artwork",
        ) { artwork ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.fillMaxSize(.65f)
                        .graphicsLayer { rotationZ = angle }
                        .clip(CircleShape)
                        .background(palette.accent)
                        .border(1.dp, palette.onAccent.copy(alpha = .72f), CircleShape),
                ) {
                    if (artwork != null) CoverBitmap(artwork, Modifier.fillMaxSize(), 0.dp)
                    Box(Modifier.size(8.dp).align(Alignment.Center).clip(CircleShape)
                        .background(if (palette.light) Color(0xFF29282C) else palette.middle))
                }
            }
        }
    }
}

@Composable
private fun ControlRail(
    palette: LockscreenPalette,
    playing: Boolean,
    repeatMode: Int,
    liked: Boolean,
    onRepeat: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(54.dp).padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(30.dp),
    ) {
        LiquidGlassCircleButton(Symbol.Repeat, "Repeat", palette.accent, repeatMode != 0, onRepeat)
        LiquidGlassCircleButton(Symbol.Next, "Next track", Color.White, false, onNext)
        LiquidGlassCircleButton(if (playing) Symbol.Pause else Symbol.Play, if (playing) "Pause" else "Play", Color.White, false, onToggle)
        LiquidGlassCircleButton(Symbol.Previous, "Previous track", Color.White, false, onPrevious)
        LiquidGlassCircleButton(Symbol.Star, "Favorite", Color(0xFFE3C57E), liked, onFavorite)
    }
}

/** Single-layer Liquid Glass circle reused from NowPlaying Vinyl mode's rail. */
@Composable
private fun LiquidGlassCircleButton(
    symbol: Symbol,
    label: String,
    tint: Color,
    active: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val reduced = LocalReducedEffects.current
    val haptic = LocalHapticFeedback.current
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reduced) 0.88f else 1f,
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.65f, stiffness = 620f), label = "lock glass press")
    val reboundScale by animateFloatAsState(
        targetValue = if (pressed && !reduced) 1.04f else 1f,
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.55f, stiffness = 460f), label = "lock glass rebound")
    val fillAlpha by animateFloatAsState(
        targetValue = if (pressed && !reduced) 0.28f else 0.12f,
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.65f, stiffness = 620f), label = "lock glass fill")
    LaunchedEffect(pressed) {
        if (pressed && !reduced) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    Box(
        Modifier
            .size(54.dp)
            .graphicsLayer { scaleX = pressScale * reboundScale; scaleY = pressScale * reboundScale }
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.16f * fillAlpha), Color.White.copy(alpha = 0.08f * fillAlpha)),
                    startY = 0f, endY = 54f,
                ),
                CircleShape,
            )
            .border(
                0.75.dp,
                Brush.verticalGradient(
                    listOf(Color.White.copy(0.42f), Color.White.copy(0.12f), Color.White.copy(0.26f)),
                ),
                CircleShape,
            )
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // Default inactive icons are crisp #FFFFFF (fixes the nearly-invisible
        // black ★ on a dark charcoal circle). Active Favorite repeats in
        // Champagne Gold #E3C57E.
        CompositionLocalProvider(LocalContentColor provides if (active) Color(0xFFE3C57E) else Color.White) {
            Glyph(symbol, Modifier.size(27.dp))
        }
    }
}

@Composable
private fun LockBottomBar(
    palette: LockscreenPalette,
    hasLyrics: Boolean,
    onLyrics: () -> Unit,
    archiveName: String,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (hasLyrics) Column(
            Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = "See all lyrics", onClick = onLyrics)
                .padding(horizontal = 18.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Glyph(
                Symbol.Chevron,
                Modifier.size(18.dp).graphicsLayer { rotationZ = -90f },
            )
            Text("See all lyrics", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = palette.text)
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.clip(CircleShape).background(palette.glass)
                .border(0.75.dp, palette.border, CircleShape)
                .padding(horizontal = 14.dp, vertical = 5.dp),
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = palette.text.copy(alpha = .85f))) { append("Archive by ") }
                    withStyle(SpanStyle(color = palette.accent, fontWeight = FontWeight.Bold)) { append(archiveName) }
                },
                fontSize = 10.sp, fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun LockLyricsSheet(
    lyrics: String,
    palette: LockscreenPalette,
    position: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    dismiss: () -> Unit,
) {
    val lines = remember(lyrics) { com.sonora.data.LrcParser.parse(lyrics).filter { it.text.isNotBlank() } }
    val synced = lines.firstOrNull()?.timeMs?.let { it >= 0 } == true
    val active by remember(lines) {
        derivedStateOf { if (synced) com.sonora.data.LrcParser.activeIndex(lines, position()) else -1 }
    }
    val listState = key(lyrics) { rememberLazyListState() }
    // Same staggered follow animation as the player's lyrics page.
    val stagger = remember(lyrics) { com.sonora.ui.nowplaying.LyricsStagger() }
    val reduced = LocalReducedEffects.current
    val density = LocalDensity.current
    val blurRadii = listOf(1.2.dp, 2.6.dp, 4.2.dp)
    var following by remember { mutableStateOf(true) }
    // Grabbing the list takes it out of follow mode; the header offers a way back.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling -> if (scrolling) following = false }
    }
    Column(
        Modifier.fillMaxSize().background(palette.bottom.copy(alpha = .98f))
            .windowInsetsPadding(WindowInsets.systemBars).padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Lyrics", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.text)
            if (!following && synced) TextButton({ following = true }) { Text("Follow", color = palette.accent) }
            TextButton({ dismiss() }) { Text("Close", color = palette.accent) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Same reading anchor as the player's lyrics page: the active line
            // sits about a third from the top, previous lines stay readable above.
            val anchor = maxHeight * .32f
            LaunchedEffect(active, following, lines, listState, reduced) {
                if (lines.isEmpty() || !following || active !in lines.indices) return@LaunchedEffect
                val gap = lines.getOrNull(active + 1)?.let { it.timeMs - lines[active].timeMs } ?: 1000L
                if (reduced) listState.scrollToItem(active)
                else stagger.follow(listState, active, (gap * .75).toInt().coerceIn(150, 580),
                    listState.layoutInfo.viewportStartOffset + with(density) { anchor.roundToPx() })
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = anchor, bottom = maxHeight * .55f),
            ) {
                itemsIndexed(lines) { index, line ->
                    com.sonora.ui.nowplaying.SyncedLine(
                        line = line,
                        next = lines.getOrNull(index + 1)?.timeMs,
                        reading = null,
                        synced = synced,
                        active = index == active,
                        highlighted = index == active,
                        position = position,
                        lag = { stagger.lagOf(index) },
                        listState = listState,
                        itemIndex = index,
                        focused = index == active,
                        manuallyScrolling = listState.isScrollInProgress && !following,
                    ) {
                        onSeek(line.timeMs.coerceIn(0, durationMs.coerceAtLeast(0)))
                        following = true
                    }
                }
            }
        }
    }
}
