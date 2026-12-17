package com.sonora.ui.lockscreen

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sonora.playback.PlaybackState
import com.sonora.ui.CoverBitmap
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.components.liquidGlass
import com.sonora.ui.panelEasing
import com.sonora.ui.theme.LocalReducedEffects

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
        // Leave room below the record for the lyric block and the controls on
        // short screens; on tall phones this is still maxWidth-driven.
        val disc = minOf(maxWidth * .98f, maxHeight * .56f)
        LockDisc(
            cover = cover,
            playing = playback.playing,
            progress = progress,
            palette = palette,
            artist = playback.artist,
            album = playback.album,
            modifier = Modifier.size(disc)
                .align(Alignment.CenterEnd)
                // Reference: the record bleeds off the right edge, only its
                // left half visible.
                .offset(x = disc * .5f, y = 0.dp),
        )
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 30.dp, vertical = 16.dp),
        ) {
            LockHeading(playback, palette, lyrics)
            Spacer(Modifier.weight(1f))
            LockBottomBar(
                palette = palette,
                hasLyrics = !lyrics.isNullOrBlank(),
                onLyrics = { lyricsOpen = true },
                archiveName = archiveName,
            )
        }
        // Lyrics sit 20 dp below the record's lower edge.
        DiscLyrics(
            lyrics, palette, progress, playback.durationMs,
            modifier = Modifier.align(Alignment.TopCenter)
                .offset(y = maxHeight * .5f + disc / 2 + 20.dp),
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
private fun LockHeading(playback: PlaybackState, palette: LockscreenPalette, lyrics: String?) {
    val line = remember(lyrics) { firstLyricLine(lyrics) }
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
        if (!line.isNullOrBlank()) Text(
            line,
            Modifier.padding(top = 12.dp),
            fontSize = 14.sp, fontWeight = FontWeight.Medium,
            color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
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
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        lines.getOrNull(active - 1)?.let {
            Text(it.text, color = palette.secondary.copy(alpha = .55f), fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        Text(lines[active].text, color = palette.text, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(vertical = 4.dp))
        lines.getOrNull(active + 1)?.let {
            Text(it.text, color = palette.secondary.copy(alpha = .55f), fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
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
    modifier: Modifier = Modifier,
) {
    // The record turns while playing; everything with text stays upright.
    var angle by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reduced = LocalReducedEffects.current
    LaunchedEffect(playing, lifecycle, reduced) {
        if (!playing || reduced) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                angle = (angle + (now - previous) / 1_000_000_000f * 6f) % 360f
                previous = now
            }
        }
    }
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2
            val center = Offset(size.width / 2, size.height / 2)
            // Black vinyl, faintly tinted by the artwork, with a glassy rim.
            val face = androidx.compose.ui.graphics.lerp(palette.bottom, Color.Black, .82f)
            drawCircle(face, radius = radius, center = center)
            drawCircle(androidx.compose.ui.graphics.lerp(face, Color.White, .06f), radius = radius * .94f, center = center)
            drawCircle(face, radius = radius * .90f, center = center)
            drawCircle(androidx.compose.ui.graphics.lerp(face, Color.Black, .45f), radius = radius * .27f, center = center)
            drawCircle(palette.border, radius = radius, center = center, style = Stroke(1.5.dp.toPx()))
            drawCircle(Color.White.copy(alpha = .14f), radius = radius * .93f, center = center, style = Stroke(1.5f))
            // Thin progress arc hugging the outer edge.
            val fraction = progress().coerceIn(0f, 1f)
            if (fraction > 0f) drawArc(
                color = Color.White.copy(alpha = .92f),
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                topLeft = Offset(center.x - radius * .97f, center.y - radius * .97f),
                size = Size(radius * 1.94f, radius * 1.94f),
                style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        // Spinning artwork label.
        Box(
            Modifier.fillMaxSize(.54f).align(Alignment.Center)
                .graphicsLayer { rotationZ = angle }
                .clip(CircleShape),
        ) { CoverBitmap(cover, Modifier.fillMaxSize(), 0.dp) }
        // Fixed legibility shade so the labels keep their contrast.
        Box(Modifier.fillMaxSize(.54f).align(Alignment.Center).clip(CircleShape)) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = .20f), Color.Transparent, Color.Black.copy(alpha = .34f)),
                    ),
                ),
            )
        }
        // Track labels over the artwork, like the reference.
        Box(Modifier.fillMaxSize(.54f).align(Alignment.Center).padding(16.dp)) {
            Text(
                artist.uppercase(),
                Modifier.align(Alignment.TopStart),
                fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold,
                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (album.isNotBlank()) Text(
                album.uppercase(),
                Modifier.align(Alignment.BottomEnd),
                fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold,
                color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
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
    val shape = RoundedCornerShape(30.dp)
    Column(
        modifier.width(54.dp)
            .liquidGlass(shape, palette.bottom.copy(alpha = .55f))
            .border(1.dp, palette.border.copy(alpha = .75f), shape)
            .padding(vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(30.dp),
    ) {
        RailButton(Symbol.Repeat, when (repeatMode) {
            1 -> "Repeat queue on"
            2 -> "Repeat one on"
            else -> "Repeat off"
        }, palette.accent, onRepeat)
        RailButton(Symbol.Previous, "Previous track", palette.accent, onPrevious)
        RailButton(if (playing) Symbol.Pause else Symbol.Play, if (playing) "Pause" else "Play", palette.accent, onToggle)
        RailButton(Symbol.Next, "Next track", palette.accent, onNext)
        RailButton(Symbol.Heart, if (liked) "Remove favorite" else "Favorite", if (liked) Color(0xFFE6455A) else palette.accent, onFavorite)
    }
}

@Composable
private fun RailButton(symbol: Symbol, label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(54.dp).clip(CircleShape).clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) { Glyph(symbol, Modifier.size(25.dp)) }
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
    val listState = rememberLazyListState()
    // Same staggered follow animation as the player's lyrics page.
    val stagger = remember { com.sonora.ui.nowplaying.LyricsStagger() }
    val reduced = LocalReducedEffects.current
    val density = LocalDensity.current
    val blur = remember(density, reduced) {
        val radius = with(density) { 2.4.dp.toPx() }
        if (reduced || android.os.Build.VERSION.SDK_INT < 31) null
        else androidx.compose.ui.graphics.BlurEffect(radius, radius, androidx.compose.ui.graphics.TileMode.Decal)
    }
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
                else stagger.follow(listState, active, (gap * .75).toInt().coerceIn(150, 580))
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
                        blur = blur,
                        position = position,
                        lag = { stagger.lagOf(index) },
                    ) {
                        onSeek(line.timeMs.coerceIn(0, durationMs.coerceAtLeast(0)))
                        following = true
                    }
                }
            }
        }
    }
}
