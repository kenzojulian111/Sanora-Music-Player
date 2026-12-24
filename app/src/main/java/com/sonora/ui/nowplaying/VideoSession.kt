package com.sonora.ui.nowplaying

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import kotlinx.coroutines.delay
import com.sonora.playback.PlaybackRuntime
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.SkipButton


internal suspend fun videoSource(context: Context, track: Track?): androidx.media3.exoplayer.source.MediaSource? {
    if (track == null) return null
    if (!track.uri.startsWith("ytm://")) {
        val uri = track.videoUri?.takeIf { it.isNotBlank() } ?: return null
        return androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
            .createMediaSource(androidx.media3.common.MediaItem.fromUri(uri))
    }
    val id = android.net.Uri.parse(track.uri).lastPathSegment ?: return null
    val extracted = com.sonora.ytm.YtmStreamResolver.extract(context, id) ?: return null
    val url = extracted.videoUrl?.takeIf { it.isNotBlank() } ?: return null
    val factory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
        androidx.media3.datasource.DefaultDataSource.Factory(context,
            androidx.media3.datasource.DefaultHttpDataSource.Factory().setDefaultRequestProperties(extracted.headers)))
    val video = factory.createMediaSource(androidx.media3.common.MediaItem.Builder().setUri(url)
        .setMimeType(extracted.videoMimeType).setMediaId(id).build())
    val audio = factory.createMediaSource(androidx.media3.common.MediaItem.Builder().setUri(extracted.url)
        .setMimeType(extracted.mimeType).build())
    return androidx.media3.exoplayer.source.MergingMediaSource(true, video, audio)
}

internal class VideoSession(
    context: Context, private val startMs: Long, play: Boolean, val next: () -> Unit, previous: () -> Unit,
) : androidx.media3.common.Player.Listener {
    val player = androidx.media3.exoplayer.ExoPlayer.Builder(context)
        .setTrackSelector(androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context).apply {
            setParameters(buildUponParameters().setMaxVideoSize(1920, 1080).setMaxVideoBitrate(8_000_000).build())
        }).build().apply {
            setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
            setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
                .setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.CONTENT_TYPE_MUSIC).build(), true)
            playWhenReady = play
        }
    var loading by mutableStateOf(true)
    var buffering by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var aspect by mutableFloatStateOf(16f / 9f)
    var failure by mutableStateOf<String?>(null)
    var retry by mutableIntStateOf(0)
    private val transport: (Int) -> Unit = { code ->
        if (!player.isReleased) when (code) {
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY -> player.play()
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_HEADSETHOOK -> toggle()
            android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> next()
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> previous()
            android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekForward()
            android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> player.seekBack()
            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_STOP -> player.pause()
        }
    }
    init {
        player.addListener(this)
        PlaybackRuntime.videoTransport = transport
    }
    fun position() = if (player.isReleased || player.mediaItemCount == 0) startMs else player.currentPosition.coerceAtLeast(0L)
    fun toggle() {
        if (!player.isReleased) player.playWhenReady = !player.playWhenReady
    }
    override fun onPlaybackStateChanged(state: Int) {
        buffering = state == androidx.media3.common.Player.STATE_BUFFERING
        if (state == androidx.media3.common.Player.STATE_READY) loading = false
        if (state == androidx.media3.common.Player.STATE_ENDED) next()
    }
    override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
        if (videoSize.width > 0 && videoSize.height > 0) aspect = videoSize.width.toFloat() / videoSize.height
    }
    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        loading = false
        failure = "Video playback failed: " + error.errorCodeName + ". Tap to retry."
        buffering = false
        playing = false
        player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() }?.let { com.sonora.ytm.YtmStreamResolver.forget(it) }
    }
    fun release() {
        if (PlaybackRuntime.videoTransport === transport) PlaybackRuntime.videoTransport = null
        player.removeListener(this)
        player.pause()
        player.clearVideoSurface()
        player.release()
    }
}

@Composable
internal fun VideoModeSurface(
    session: VideoSession, title: String, artist: String, fallbackDuration: Long, onPrevious: () -> Unit, onNext: () -> Unit,
) {
    val player = session.player
    if (player.isReleased) return
    val loading = session.loading
    val buffering = session.buffering
    val failure = session.failure
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val videoHeight = minOf(cfg.screenHeightDp.dp * .67f, cfg.screenWidthDp.dp / session.aspect.coerceIn(.5f, 3f)).coerceAtLeast(180.dp)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (player.mediaItemCount > 0 && !loading && failure == null) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { context -> android.view.TextureView(context).apply {
                    contentDescription = "Music video"
                    if (!player.isReleased) player.setVideoTextureView(this)
                } },
                modifier = Modifier.fillMaxWidth().height(videoHeight).align(Alignment.TopCenter)
                    .clickable { session.toggle() },
                onRelease = { if (!player.isReleased) player.clearVideoTextureView(it) },
            )
        }
        if (loading || buffering || failure != null || player.mediaItemCount == 0) {
            Column(Modifier.align(Alignment.Center).padding(28.dp), horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if (loading || buffering || failure == null) CircularProgressIndicator(color=Color(0xFFE3C57E))
                if (failure != null) {
                    Text(failure, color=Color.White, style=MaterialTheme.typography.bodyMedium)
                    Button({ session.failure = null; session.loading = true; session.retry++ }) { Text("Retry") }
                } else {
                    Text("Loading music video…", color=Color.White, style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.58f), Color.Black.copy(.88f))))
            .navigationBarsPadding().padding(start=22.dp, end=22.dp, top=36.dp, bottom=16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(title, maxLines=1, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.titleMedium, color=Color.White)
            Text(artist, maxLines=1, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.bodySmall, color=Color.White.copy(.70f))
            VideoScrubber(session, player.duration.takeIf { it > 0 } ?: fallbackDuration)
            Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.SpaceEvenly) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    SkipButton(Symbol.Previous, onPrevious, 28.dp)
                    IconButton(onClick=session::toggle) {
                        Glyph(if(session.playing) Symbol.Pause else Symbol.Play, Modifier.size(38.dp))
                    }
                    SkipButton(Symbol.Next, onNext, 28.dp)
                }
            }
        }
    }
}

@Composable
internal fun VideoScrubber(session: VideoSession, durationMs: Long) {
    var preview by remember { mutableStateOf<Float?>(null) }
    var position by remember { mutableLongStateOf(session.position()) }
    val player = session.player
    LaunchedEffect(session.playing, session.loading, preview != null) {
        if (preview == null) while (!player.isReleased) {
            position = session.position()
            if (!session.playing) break
            delay(200)
        }
    }
    Slider(value = preview ?: if (durationMs > 0) (position.toFloat()/durationMs).coerceIn(0f,1f) else 0f,
        onValueChange = { preview = it },
        onValueChangeFinished = {
            preview?.let {
                position = (it * durationMs).toLong()
                if (!player.isReleased) player.seekTo(position)
            }
            preview = null
        },
        enabled = durationMs > 0 && !player.isReleased && player.mediaItemCount > 0,
        colors=SliderDefaults.colors(thumbColor=Color(0xFFE3C57E),activeTrackColor=Color(0xFFE3C57E),inactiveTrackColor=Color.White.copy(.28f)))
}
