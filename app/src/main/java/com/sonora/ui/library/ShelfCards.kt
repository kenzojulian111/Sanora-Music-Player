@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.sonora.ui.library

import com.sonora.data.driveAlbum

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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.ui.*
import com.sonora.ui.nowplaying.PlayerArtwork
import com.sonora.ui.theme.rememberReduceMotionEnabled
import com.sonora.ui.theme.sonoraPressScale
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
            value = withContext(Dispatchers.Default) { PlayerArtwork.paletteFor(bitmap).container }
            coverTints[bitmap] = value
        }.value
    }
}

internal class AlbumMotion(val scope: androidx.compose.animation.SharedTransitionScope, val page: androidx.compose.animation.AnimatedVisibilityScope)
internal val LocalAlbumMotion = staticCompositionLocalOf<AlbumMotion?> { null }

@Composable
internal fun Modifier.albumMotion(id: String?): Modifier {
    val motion = LocalAlbumMotion.current ?: return this
    if (id == null || rememberReduceMotionEnabled()) return this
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
    Column(modifier.sonoraPressScale(presses, .98f)
        .clickable(presses, LocalIndication.current, onClick = onClick)) {
        Box(Modifier.albumMotion(albumKey(cover))) {
            CoverBitmap(bitmap, Modifier.fillMaxWidth().aspectRatio(1f), 12.dp)
            if (remember(tracks) { tracks.driveAlbum() }) DriveBadge(Modifier.align(Alignment.TopStart).padding(8.dp))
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
internal fun CompactCover(track: Track, playing: Boolean, active: Boolean = playing) {
    Box {
        CoverArt(track, Modifier.size(44.dp), cornerRadius = 7.dp, pixels = 160)
        if (active) com.sonora.ui.theme.MiniEqualizer(Modifier.align(Alignment.Center), playing && com.sonora.ui.theme.LocalCatalogPlaying.current)
    }
}
