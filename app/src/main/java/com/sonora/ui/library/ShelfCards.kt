@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.sonora.ui.library

import android.graphics.Bitmap
import java.util.WeakHashMap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.ui.*
import com.sonora.ui.nowplaying.PlayerArtwork
import kotlinx.coroutines.*

@Composable
internal fun AlbumHiResMark(tracks: List<Track>, modifier: Modifier = Modifier) {
    val qualifying = remember(tracks) { tracks.count { it.isHiRes } }
    if (qualifying > 0) HiResMark(modifier, mixed = qualifying < tracks.size)
}

// UI-thread access only. An evicted cover can also release its sampled tint.
private val coverTints = WeakHashMap<Bitmap, Color>()

@Composable
internal fun albumTint(bitmap: Bitmap?): Color {
    if (bitmap == null) return Color.Black
    return key(bitmap) {
        coverTints[bitmap] ?: produceState(Color.Black) {
            value = withContext(Dispatchers.Default) { PlayerArtwork.from(bitmap).palette.container }
            coverTints[bitmap] = value
        }.value
    }
}

internal class AlbumMotion(val scope: androidx.compose.animation.SharedTransitionScope, val page: androidx.compose.animation.AnimatedVisibilityScope)
internal val LocalAlbumMotion = staticCompositionLocalOf<AlbumMotion?> { null }

@Composable
internal fun Modifier.albumMotion(id: String?): Modifier {
    val motion = LocalAlbumMotion.current ?: return this
    if (id == null) return this
    return with(motion.scope) { sharedElement(rememberSharedContentState(id), motion.page) }
}

@Composable
internal fun AlbumCard(tracks: List<Track>, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cover = remember(tracks) { tracks.albumCover() } ?: return
    val bitmap = rememberCoverBitmap(cover, 480)
    val badge = albumTint(bitmap)
    val format = when {
        tracks.any { it.endFrame != null } -> "CUE Album"
        tracks.any { it.mimeType != cover.mimeType || it.bitDepth != cover.bitDepth } -> "Mixed formats"
        cover.bitDepth != null -> "${cover.formatLabel().substringBefore(" · ")} · ${cover.bitDepth}-bit"
        else -> cover.formatLabel()
    }
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    val scale = androidx.compose.animation.core.animateFloatAsState(if (pressed) .98f else 1f,
        androidx.compose.animation.core.tween(if (pressed) 80 else 160), label = "album press")
    Column(modifier.graphicsLayer { scaleX = scale.value; scaleY = scaleX }
        .clickable(presses, LocalIndication.current, onClick = onClick)) {
        Box(Modifier.albumMotion(albumKey(cover))) {
            CoverBitmap(bitmap, Modifier.fillMaxWidth().aspectRatio(1f), 12.dp)
            AlbumHiResMark(tracks, Modifier.align(Alignment.TopEnd).padding(8.dp))
            Text(format, Modifier.align(Alignment.BottomStart).padding(8.dp)
                .background(badge.compositeOver(Color.Black).copy(alpha = .94f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(cover.album, Modifier.padding(top = 7.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(cover.albumArtist.ifBlank { cover.artist }, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun CompactCover(track: Track, playing: Boolean) {
    Box {
        CoverArt(track, Modifier.size(44.dp), cornerRadius = 7.dp, pixels = 320)
        if (playing) SearchPlayingBars(Modifier.align(Alignment.Center))
    }
}

private val PLAYING_BAR_MINIMUMS = floatArrayOf(0.38f, 0.78f, 0.52f)

/**
 * Bar [index]'s height at [ms]: up from [minimum] to full and back down over
 * its own period, then the same again in reverse, so the three drift in and
 * out of step rather than marching.
 */
private fun playingBarHeight(index: Int, minimum: Float, ms: Long): Float {
    val duration = 520 + index * 130
    val peak = 260 + index * 50
    var t = (ms % (2L * duration)).toInt()
    if (t > duration) t = 2 * duration - t
    return if (t <= peak) {
        minimum + (1f - minimum) * t / peak
    } else {
        1f - (1f - minimum) * (t - peak) / (duration - peak)
    }
}

@Composable
private fun SearchPlayingBars(modifier: Modifier) {
    // Time in motion rather than an animation per bar: read only in the draw
    // below, so a frame of it redraws this canvas and never recomposes or
    // re-lays out the row it sits in.
    val elapsedNanos = remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var last = Long.MIN_VALUE
        while (true) {
            withFrameNanos { now ->
                if (last != Long.MIN_VALUE) elapsedNanos.longValue += now - last
                last = now
            }
            delay(32)
        }
    }
    // The plate is a fixed square so only the bars move, never the box around them.
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.52f)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(width = 13.dp, height = 14.dp)) {
            val barWidth = 3.dp.toPx()
            val step = barWidth + 2.dp.toPx()
            val corner = CornerRadius(minOf(2.dp.toPx(), barWidth / 2f))
            val ms = elapsedNanos.longValue / 1_000_000L
            PLAYING_BAR_MINIMUMS.forEachIndexed { index, minimum ->
                val height = size.height * playingBarHeight(index, minimum, ms)
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(index * step, size.height - height),
                    size = Size(barWidth, height),
                    cornerRadius = corner,
                )
            }
        }
    }
}
