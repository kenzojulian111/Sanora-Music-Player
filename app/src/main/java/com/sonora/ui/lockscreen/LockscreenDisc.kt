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
import androidx.compose.ui.draw.shadow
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
        val disc = maxWidth * .82f
        LockDisc(
            cover = cover,
            progress = progress,
            palette = palette,
            artist = playback.artist,
            album = playback.album,
            modifier = Modifier.size(disc)
                .align(Alignment.CenterEnd)
                .offset(x = disc * .35f, y = -maxHeight * .09f),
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
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 30.dp),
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

@Composable
private fun LockDisc(
    cover: Bitmap?,
    progress: () -> Float,
    palette: LockscreenPalette,
    artist: String,
    album: String,
    modifier: Modifier = Modifier,
) {
    val face = palette.bottom
    val rim = androidx.compose.ui.graphics.lerp(face, Color.Black, .22f)
    val well = androidx.compose.ui.graphics.lerp(face, Color.Black, .40f)
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2
            val center = Offset(size.width / 2, size.height / 2)
            // Flat record in a deeper shade of the artwork (reference style):
            // no grooves, just a rim and the recessed artwork well.
            drawCircle(face, radius = radius, center = center)
            drawCircle(rim, radius = radius * .94f, center = center)
            drawCircle(face, radius = radius * .90f, center = center)
            drawCircle(well, radius = radius * .27f, center = center)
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
        // Artwork well, shaded top and bottom so the labels stay legible.
        Box(Modifier.fillMaxSize(.54f).align(Alignment.Center).clip(CircleShape)) {
            CoverBitmap(cover, Modifier.fillMaxSize(), 0.dp)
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
            .shadow(26.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape).background(androidx.compose.ui.graphics.lerp(palette.bottom, Color.Black, .30f))
            .border(0.75.dp, palette.border.copy(alpha = .6f), shape).padding(vertical = 26.dp),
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
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.clip(CircleShape).background(palette.glass)
                .border(0.75.dp, palette.border, CircleShape)
                .padding(horizontal = 22.dp, vertical = 8.dp),
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = palette.text.copy(alpha = .85f))) { append("Archive by ") }
                    withStyle(SpanStyle(color = palette.accent, fontWeight = FontWeight.Bold)) { append(archiveName) }
                },
                fontSize = 12.sp, fontWeight = FontWeight.Medium,
            )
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
