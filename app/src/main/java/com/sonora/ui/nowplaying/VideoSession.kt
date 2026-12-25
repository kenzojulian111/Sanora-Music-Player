package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.sonora.playback.PlaybackState
import com.sonora.playback.VideoPresentation
import com.sonora.playback.YtmVideoEngine

internal fun videoAudioCodec(mime: String?) = when (val value = mime?.substringBefore(';')?.substringAfter('/')) {
    "opus" -> "Opus"
    "mp4a-latm", "aac" -> "AAC"
    else -> value?.uppercase() ?: "Audio"
}

internal fun Modifier.videoTitleFade() = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val mask = Brush.horizontalGradient(0f to Color.Transparent, .045f to Color.Black,
        .955f to Color.Black, 1f to Color.Transparent)
    onDrawWithContent { drawContent(); drawRect(mask, blendMode = BlendMode.DstIn) }
}.padding(horizontal = 8.dp)

@Composable
internal fun VideoModeSurface(
    session: YtmVideoEngine?, state: VideoPresentation?, cover: Bitmap?, playback: PlaybackState,
    notice: String?, fullscreen: Boolean, onFullscreen: (Boolean) -> Unit, onToggle: () -> Unit,
    positionMs: () -> Long, onSeek: (Long) -> Unit, scroll: ScrollState, panel: @Composable () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
    val active = lifecycle == Lifecycle.State.RESUMED && session != null
    val message = notice ?: playback.error ?: state?.failure
        ?: if (session == null && !playback.buffering) "Video unavailable · Audio only" else null
    LaunchedEffect(message) { if (message != null && fullscreen) onFullscreen(false) }
    // The TextureView stays at the same composition slot across rotation and resizing.
    BoxWithConstraints(Modifier.fillMaxSize().then(if (fullscreen) Modifier.background(Color.Black)
        else Modifier.statusBarsPadding().padding(top = 84.dp))) {
        val wide = maxWidth > maxHeight && maxWidth >= 540.dp
        val frameWidth = minOf(if (wide) maxWidth * .52f else maxWidth,
            maxHeight * (if (wide) 1f else .54f) * 16f / 9f)
        val frameHeight = frameWidth * 9f / 16f
        val area = if (fullscreen) Modifier.fillMaxSize() else Modifier
            .align(if (wide) Alignment.CenterStart else Alignment.TopCenter)
            .width(frameWidth).padding(horizontal = 14.dp)
            .aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp))
        Box(area.background(Color.Black).semantics {
            contentDescription = "Now Playing artwork"
            stateDescription = "Video"
        }, contentAlignment = Alignment.Center) {
            if (active && message == null) key(session) {
                VideoTexture(session, state?.aspect ?: (16f / 9f), playback.playing)
            }
            if (!active || state?.firstFrame != true || message != null) {
                PlayerCover(cover, Modifier.matchParentSize())
            }
            if (message != null) {
                val retry = session != null && state?.failure != null && playback.error == null
                Text(if (retry) "$message · Retry video" else message, Modifier.align(Alignment.BottomCenter).padding(12.dp)
                    .clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(.75f))
                    .then(if (retry) Modifier.clickable(onClick = session::retryVideo) else Modifier)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                    color = Color.White, style = MaterialTheme.typography.labelMedium)
            } else if (active) {
                if (state?.firstFrame != true || state.buffering) {
                    CircularProgressIndicator(Modifier.size(32.dp), color = Color.White, strokeWidth = 2.dp)
                }
                key(session) {
                    VideoOverlay(playback.title, playback.playing, fullscreen, onFullscreen,
                        state?.renderedHeight, state?.available.orEmpty(), state?.selected,
                        session::chooseQuality, onToggle) {
                        PlayerProgress(playback.currentId, playback.durationMs, positionMs, onSeek, compact = true)
                    }
                }
            } else if (notice == null && playback.buffering) {
                CircularProgressIndicator(Modifier.size(32.dp), color = Color.White, strokeWidth = 2.dp)
            }
        }
        if (!fullscreen) {
            val clearance = if (wide) Modifier.padding(start = frameWidth) else Modifier.padding(top = frameHeight + 6.dp)
            BoxWithConstraints(Modifier.fillMaxSize().then(clearance)) {
                val height = maxHeight
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    Box(Modifier.fillMaxWidth().heightIn(min = height), propagateMinConstraints = true) { panel() }
                }
            }
        }
    }
}

@Composable
private fun VideoTexture(session: YtmVideoEngine, aspect: Float, keepAwake: Boolean) {
    var texture by remember { mutableStateOf<TextureView?>(null) }
    AndroidView(
        factory = { context -> TextureView(context).apply { contentDescription = "Music video" } },
        modifier = Modifier.aspectRatio(aspect.takeIf { it.isFinite() && it > 0 } ?: (16f / 9f)),
        update = { view -> texture = view; view.keepScreenOn = keepAwake },
        onRelease = { session.detach(it) },
    )
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Capture the same view that keyed this effect. AndroidView.update can run
    // between composition and effect dispatch, before the first recomposition.
    val view = texture ?: return
    DisposableEffect(session, view, lifecycle) {
        // Act on pause even if the window stops receiving Compose frames immediately.
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) session.attach(view)
            if (event == Lifecycle.Event.ON_PAUSE) session.detach(view)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.detach(view)
        }
    }
}
