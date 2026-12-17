package com.sonora.ui.lockscreen

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
) {
    var liked by remember { mutableStateOf(false) }
    var lyricsOpen by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val disc = maxWidth * 1.5f
        LockDisc(
            cover = cover,
            playing = playback.playing,
            progress = progress,
            palette = palette,
            modifier = Modifier.size(disc)
                .align(Alignment.CenterEnd)
                .offset(x = disc / 2 + maxWidth * .02f, y = 0.dp),
        )
        LockDiscLabels(
            artist = playback.artist,
            album = playback.album,
            palette = palette,
            modifier = Modifier.align(Alignment.CenterEnd)
                .width(maxWidth * .27f)
                .fillMaxHeight(.36f)
                .offset(y = -maxHeight * .055f)
                .padding(end = 14.dp),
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
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 36.dp).offset(y = -maxHeight * .09f),
        )
        if (lyricsOpen && !lyrics.isNullOrBlank()) LockLyricsSheet(lyrics, palette) { lyricsOpen = false }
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
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = palette.accent, fontSize = 31.sp, fontWeight = FontWeight.ExtraBold)) {
                    append(playback.title.uppercase())
                }
                withStyle(SpanStyle(color = palette.accent.copy(alpha = .84f), fontSize = 22.sp, fontWeight = FontWeight.Bold)) {
                    append(" – ")
                }
                withStyle(SpanStyle(color = palette.secondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)) {
                    append(playback.artist.uppercase())
                }
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!line.isNullOrBlank()) Text(
            line,
            Modifier.padding(top = 10.dp),
            fontSize = 14.sp, fontWeight = FontWeight.Medium,
            color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LockDisc(
    cover: Bitmap?,
    playing: Boolean,
    progress: () -> Float,
    palette: LockscreenPalette,
    modifier: Modifier = Modifier,
) {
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
            drawCircle(
                Brush.radialGradient(listOf(palette.middle, palette.bottom), center = center, radius = radius),
                radius = radius, center = center,
            )
            for (i in 0..22) drawCircle(
                palette.text.copy(alpha = .05f),
                radius = radius * (.5f + i * .022f), center = center,
                style = Stroke(1f),
            )
            drawCircle(palette.border, radius = radius, center = center, style = Stroke(1.dp.toPx()))
            drawCircle(palette.top.copy(alpha = .92f), radius = radius * .5f, center = center)
            val fraction = progress().coerceIn(0f, 1f)
            if (fraction > 0f) drawArc(
                color = palette.accent,
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                topLeft = Offset(center.x - radius + 3, center.y - radius + 3),
                size = Size(radius * 2 - 6, radius * 2 - 6),
                style = Stroke(3.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        Box(
            Modifier.fillMaxSize(.73f).align(Alignment.Center)
                .graphicsLayer { rotationZ = angle }
                .clip(CircleShape),
        ) { CoverBitmap(cover, Modifier.fillMaxSize(), 0.dp) }
    }
}

@Composable
private fun LockDiscLabels(
    artist: String,
    album: String,
    palette: LockscreenPalette,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.SpaceBetween) {
        Text(
            artist.uppercase(), fontSize = 11.sp, letterSpacing = 2.sp,
            fontWeight = FontWeight.SemiBold, color = palette.text.copy(alpha = .92f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            album.uppercase(), fontSize = 11.sp, letterSpacing = 2.sp,
            fontWeight = FontWeight.SemiBold, color = palette.text.copy(alpha = .92f),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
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
        modifier.width(54.dp).clip(shape).background(palette.glass)
            .border(0.75.dp, palette.border, shape).padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RailButton(Symbol.Repeat, if (repeatMode != 0) "Repeat off" else "Repeat", if (repeatMode != 0) palette.accent else palette.secondary, onRepeat)
        RailButton(Symbol.Previous, "Previous track", palette.accent, onPrevious)
        RailButton(if (playing) Symbol.Pause else Symbol.Play, if (playing) "Pause" else "Play", palette.accent, onToggle)
        RailButton(Symbol.Next, "Next track", palette.accent, onNext)
        RailButton(Symbol.Heart, if (liked) "Remove favorite" else "Favorite", if (liked) Color(0xFFE6455A) else palette.secondary, onFavorite)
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
            Text("See all lyrics", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = palette.accent)
        }
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.clip(CircleShape).background(palette.glass)
                .border(0.75.dp, palette.border, CircleShape)
                .padding(horizontal = 22.dp, vertical = 8.dp),
        ) {
            Text("Archive by $archiveName", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.secondary)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun LockLyricsSheet(lyrics: String, palette: LockscreenPalette, dismiss: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(palette.bottom.copy(alpha = .98f))
            .windowInsetsPadding(WindowInsets.systemBars).padding(24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Lyrics", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.text)
            TextButton({ dismiss() }) { Text("Close", color = palette.accent) }
        }
        Text(
            lyrics.replace(Regex("""\[[^\]]+\]"""), "").trim(),
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            fontSize = 15.sp, lineHeight = 24.sp, color = palette.text.copy(alpha = .9f),
        )
    }
}
