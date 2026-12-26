package com.sonora.ui.lockscreen

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonora.data.LrcParser
import com.sonora.data.LyricLine
import com.sonora.playback.PlaybackState
import com.sonora.ui.Glyph
import com.sonora.ui.TransportGlyph
import com.sonora.ui.rememberSkipMotion
import com.sonora.ui.theme.MotionTokens
import com.sonora.ui.Symbol
import com.sonora.ui.components.PictureDisc
import com.sonora.ui.panelEasing
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.LocalPersistentLyricsControls
import com.sonora.ui.nowplaying.LyricPreviewTransition
import com.sonora.ui.theme.SonoraAccent
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * The reference lockscreen: track heading on top, a vertical control rail on
 * the left, a huge record bleeding off the right edge, lyrics and the archive
 * credit at the bottom.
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
    liked: Boolean,
    onFavorite: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    var lyricsOpen by remember { mutableStateOf(false) }
    val reduced = LocalPersistentLyricsControls.current
    // The heading, three-line preview and expanded sheet share the same parse.
    val lines = remember(lyrics) { LrcParser.parse(lyrics.orEmpty()).filter { it.text.isNotBlank() } }
    val showingLyrics = lyricsOpen && !lyrics.isNullOrBlank()
    val sheet = remember { MutableTransitionState(false) }
    sheet.targetState = showingLyrics
    Box(Modifier.fillMaxSize()) {
        // Keep the deck through the fade only. Release its rotating layer and
        // remove both hidden lyric previews once the full lyrics have settled.
        if (!sheet.currentState || !showingLyrics) Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)
                .padding(vertical = 16.dp),
        ) {
            Box(Modifier.padding(horizontal = 30.dp)) {
                LockHeading(
                    playback = playback,
                    palette = palette,
                    lyrics = lyrics,
                    lines = lines,
                    position = { (progress() * playback.durationMs).toLong() },
                )
            }
            // Reserve space for both lyrics and the archive footer before sizing the deck.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 10.dp)) {
                val disc = minOf(maxWidth * 1.1f, maxHeight)
                PictureDisc(
                    cover = cover,
                    playing = playback.playing && !showingLyrics,
                    diameterDp = disc,
                    modifier = Modifier.align(Alignment.CenterEnd).offset(x = disc * .33f),
                )
                ControlRail(
                    playing = playback.playing,
                    repeatMode = playback.repeatMode,
                    liked = liked,
                    onRepeat = onRepeat,
                    onPrevious = onPrevious,
                    onToggle = onToggle,
                    onNext = onNext,
                    onFavorite = onFavorite,
                    availableHeight = maxHeight,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 30.dp),
                )
            }
            DiscLyrics(
                lines = lines,
                palette = palette,
                fraction = progress,
                durationMs = playback.durationMs,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            LockBottomBar(
                palette = palette,
                hasLyrics = !lyrics.isNullOrBlank(),
                onLyrics = { lyricsOpen = true },
                archiveName = archiveName,
            )
        }
        AnimatedVisibility(
            visibleState = sheet,
            // Same motion as the player's lyric page transition.
            enter = if (reduced) fadeIn(tween(100))
                else fadeIn(tween(180, 40)) + slideInVertically(tween(280, easing = panelEasing)) { it / 3 },
            exit = if (reduced) fadeOut(tween(80))
                else fadeOut(tween(140)) + slideOutVertically(tween(180, easing = panelEasing)) { -it / 3 },
        ) {
            LockLyricsSheet(
                lines = lines,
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
    lines: List<LyricLine>,
    position: () -> Long,
) {
    val active by remember(lines, position) {
        derivedStateOf {
            if (lines.isEmpty()) -1
            else LrcParser.activeIndex(lines, position()).coerceAtLeast(0)
        }
    }
    val activeLine = lines.getOrNull(active)
    val lyric = activeLine?.text ?: remember(lyrics) { firstLyricLine(lyrics) }.orEmpty()
    val reduced = LocalPersistentLyricsControls.current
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
            val cut by remember(line, displayed, position) {
                derivedStateOf(structuralEqualityPolicy()) {
                    line?.takeIf { it.marks.isNotEmpty() }?.sungOffset(position())?.toInt()?.coerceIn(0, displayed.length) ?: 0
                }
            }
            val annotated = remember(displayed, cut, palette) { buildAnnotatedString {
                if (line?.marks.isNullOrEmpty()) {
                    withStyle(SpanStyle(color = palette.text.copy(alpha = .82f))) { append(displayed) }
                } else {
                    withStyle(SpanStyle(color = palette.accent, fontWeight = FontWeight.SemiBold)) { append(displayed.take(cut)) }
                    withStyle(SpanStyle(color = palette.text.copy(alpha = .82f))) { append(displayed.drop(cut)) }
                }
            } }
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
private fun DiscLyrics(lines: List<LyricLine>, palette: LockscreenPalette, fraction: () -> Float, durationMs: Long, modifier: Modifier = Modifier) {
    if (lines.isEmpty()) return
    val active by remember(lines, durationMs, fraction) {
        derivedStateOf {
            val position = (fraction() * durationMs).toLong()
            LrcParser.activeIndex(lines, position).coerceAtLeast(0)
        }
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        LyricSlot(lines.getOrNull(active - 1)?.text.orEmpty(), palette.secondary.copy(alpha = .55f),
            11.sp, FontWeight.Normal)
        LyricSlot(lines[active].text, palette.text, 15.sp, FontWeight.Bold,
            Modifier.padding(vertical = 2.dp))
        LyricSlot(lines.getOrNull(active + 1)?.text.orEmpty(), palette.secondary.copy(alpha = .55f),
            11.sp, FontWeight.Normal)
    }
}

@Composable
private fun LyricSlot(
    text: String,
    color: Color,
    size: androidx.compose.ui.unit.TextUnit,
    weight: FontWeight,
    modifier: Modifier = Modifier,
) {
    LyricPreviewTransition(text, modifier.fillMaxWidth()) { line, effect ->
        Text(
            line,
            color = color,
            fontSize = size,
            fontWeight = weight,
            maxLines = if (size.value > 14f) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().then(effect),
        )
    }
}

@Composable
private fun ControlRail(
    playing: Boolean,
    repeatMode: Int,
    liked: Boolean,
    onRepeat: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onFavorite: () -> Unit,
    availableHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val size = minOf(54.dp, availableHeight / 5.8f)
    val gap = ((availableHeight - size * 5) / 4).coerceIn(0.dp, 30.dp)
    Column(
        modifier.width(size),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        LiquidGlassCircleButton(Symbol.Repeat, "Repeat", repeatMode != 0, onRepeat)
        LiquidGlassCircleButton(Symbol.Next, "Next track", false, onNext)
        LiquidGlassCircleButton(if (playing) Symbol.Pause else Symbol.Play, if (playing) "Pause" else "Play", false, onToggle)
        LiquidGlassCircleButton(Symbol.Previous, "Previous track", false, onPrevious)
        LiquidGlassCircleButton(Symbol.Star, if (liked) "Remove favorite" else "Favorite", liked, onFavorite)
    }
}

private fun Modifier.discGlass(): Modifier = this.background(
    Brush.verticalGradient(listOf(Color.White.copy(.16f), Color.White.copy(.08f))),
    CircleShape,
).border(
    .75.dp,
    Brush.verticalGradient(listOf(Color.White.copy(.42f), Color.White.copy(.12f), Color.White.copy(.26f))),
    CircleShape,
)

@Composable
private fun LiquidGlassCircleButton(
    symbol: Symbol,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val reduced = LocalReducedEffects.current
    val haptic = LocalHapticFeedback.current
    val scale = remember { Animatable(1f) }
    val skip = rememberSkipMotion(symbol)
    val boost by animateFloatAsState(
        targetValue = if (pressed && !reduced) .16f else if (active) .04f else 0f,
        animationSpec = if (reduced) tween(0) else MotionTokens.GlassPress,
        label = "lock glass flare",
    )
    LaunchedEffect(pressed, reduced) {
        when {
            reduced -> scale.snapTo(1f)
            pressed -> {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scale.animateTo(.88f, MotionTokens.GlassPress)
            }
            scale.value != 1f -> {
                scale.animateTo(1.04f, tween(90))
                scale.animateTo(1f, MotionTokens.GlassRebound)
            }
        }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .drawWithCache {
                onDrawBehind { drawCircle(Color.White, alpha = boost) }
            }
            .discGlass()
            .clickable(interactionSource = interactionSource, indication = null) { skip?.tap(); onClick() }
            .semantics {
                contentDescription = label
                if (symbol == Symbol.Star || symbol == Symbol.Repeat) stateDescription = if (active) "On" else "Off"
            },
        contentAlignment = Alignment.Center,
    ) {
        // Glyph takes its tint from LocalContentColor, not the artwork palette.
        CompositionLocalProvider(LocalContentColor provides if (active) SonoraAccent else Color.White) {
            if (skip != null) TransportGlyph(symbol, Modifier.size(27.dp), skip.progress)
            else Glyph(symbol, Modifier.size(27.dp))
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
            Modifier.discGlass()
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
    lines: List<LyricLine>,
    palette: LockscreenPalette,
    position: () -> Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    dismiss: () -> Unit,
) {
    val synced = lines.firstOrNull()?.timeMs?.let { it >= 0 } == true
    val active by remember(lines, position) {
        derivedStateOf { if (synced) LrcParser.activeIndex(lines, position()) else -1 }
    }
    val listState = key(lines) { rememberLazyListState() }
    // Same staggered follow animation as the player's lyrics page.
    val stagger = remember(lines) { com.sonora.ui.nowplaying.LyricsStagger() }
    val reduced = LocalPersistentLyricsControls.current
    val density = LocalDensity.current
    var following by remember(lines) { mutableStateOf(true) }
    // Grabbing the list takes it out of follow mode; the header offers a way back.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) following = false }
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
                        browsing = !following,
                    ) {
                        onSeek(line.timeMs.coerceIn(0, durationMs.coerceAtLeast(0)))
                        following = true
                    }
                }
            }
        }
    }
}
