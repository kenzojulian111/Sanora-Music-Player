@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.playback

import android.content.Context
import android.net.Uri
import android.view.TextureView
import androidx.media3.common.*
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.sonora.core.audio.*
import com.sonora.ytm.YtmStreamResolver
import com.sonora.ytm.YtmStreamResolver.Extracted
import com.sonora.ytm.preferredVideoMimeTypes
import com.sonora.ytm.selectVideoHeight
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException

internal data class VideoPresentation(
    val available: List<Int> = emptyList(),
    val selected: Int? = null,
    val renderedHeight: Int? = null,
    val aspect: Float = 16f / 9f,
    val firstFrame: Boolean = false,
    val buffering: Boolean = false,
    val failure: String? = null,
    val audioKbps: Int? = null,
)

/** One service-owned clock, even when the Video layout isn't composed. Only an
 * online music video gets this engine. Audio focus and the queue stay in the session. */
internal class YtmVideoEngine(
    context: Context,
    private var audio: Extracted,
    private val resolveVideo: suspend (Context, String, Int?) -> Extracted? = YtmStreamResolver::extractVideo,
    private val dataSourceFactory: ((Extracted, Boolean) -> DataSource.Factory)? = null,
) : SonoraPlaybackEngine, Player.Listener {
    val videoId = audio.videoId
    val presentation = MutableStateFlow(VideoPresentation())
    override val playbackState = MutableStateFlow(EngineState.Idle)
    override val progress = MutableStateFlow(PlaybackProgress())
    override val diagnostics = MutableStateFlow(AudioSignalPathDiagnostics())
    override val transitions = MutableSharedFlow<TrackTransitionEvent>()

    private val app = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val requests = VideoRequests<Extracted>(scope)
    private val renderers = VideoRenderers(app)
    private val player = ExoPlayer.Builder(app, renderers).build().apply {
        setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
        trackSelectionParameters = trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setPreferredVideoMimeTypes(*preferredVideoMimeTypes.toTypedArray()).build()
        addListener(this@YtmVideoEngine)
    }
    private var merged: Extracted? = null
    private var surface: TextureView? = null
    private var frameTimeout: Job? = null
    private var started = false
    private var closed = false
    private var audioRefreshUsed = false
    private var refreshingAudio = false
    private var opening: CompletableDeferred<Unit>? = null

    private fun source(stream: Extracted, video: Boolean): MediaSource {
        val transport = dataSourceFactory?.invoke(stream, video) ?: DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(stream.headers).setConnectTimeoutMs(8_000).setReadTimeoutMs(8_000)
        val factory = ProgressiveMediaSource.Factory(transport)
        if (video) factory.setLoadErrorHandlingPolicy(object : DefaultLoadErrorHandlingPolicy(0) {
            // The retry budget belongs to VideoRequests. Do not retry a stale URL inside Media3.
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo) = C.TIME_UNSET
        })
        val item = MediaItem.Builder().setMediaId(videoId)
            .setUri(if (video) requireNotNull(stream.videoUrl) else stream.url)
            .setMimeType((if (video) stream.videoMimeType else stream.mimeType)?.substringBefore(';')).build()
        return FilteringMediaSource(factory.createMediaSource(item), if (video) C.TRACK_TYPE_VIDEO else C.TRACK_TYPE_AUDIO)
    }

    private fun setSource(video: Extracted?, positionMs: Long) {
        val audioSource = source(audio, false)
        // Keep the original audio URL, headers and timeline as the master.
        val media = if (video == null) audioSource else MergingMediaSource(true, audioSource, source(video, true))
        merged = video
        enableVideo(video != null && requests.enabled)
        player.setMediaSource(media, positionMs.coerceAtLeast(0))
        player.prepare()
    }

    private fun enableVideo(enabled: Boolean) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled).build()
    }

    fun attach(view: TextureView) {
        if (closed || surface === view) return
        surface?.let(::detach)
        surface = view
        requests.attach(videoId, view)
        player.setVideoTextureView(view)
        if (merged != null) {
            enableVideo(true)
            awaitFrame()
        } else if (!refreshingAudio) requestVideo(presentation.value.selected)
    }

    fun detach(view: TextureView) {
        if (closed || !requests.detach(view)) return
        surface = null
        frameTimeout?.cancel()
        enableVideo(false)
        player.clearVideoTextureView(view)
        // Disabling a renderer cannot unblock an unprepared child of MergingMediaSource.
        if (merged != null && !presentation.value.firstFrame && player.playbackState == Player.STATE_BUFFERING) {
            setSource(null, player.currentPosition)
        }
        presentation.value = presentation.value.copy(firstFrame = false, renderedHeight = null, buffering = false)
    }

    fun retryVideo() {
        if (closed || presentation.value.failure == null) return
        // Re-creating the texture will request fresh video, without resetting the HTTP retry budget.
        merged = null
        presentation.value = presentation.value.copy(failure = null)
    }

    fun chooseQuality(height: Int?) = requestVideo(selectVideoHeight(height, presentation.value.available))

    private fun requestVideo(height: Int?) {
        if (closed || !requests.enabled || refreshingAudio) return
        frameTimeout?.cancel()
        presentation.value = presentation.value.copy(failure = null, buffering = true)
        requests.resolve({ resolveVideo(app, videoId, height) }) { stream, error ->
            if (stream == null || stream.videoId != videoId || stream.videoUrl.isNullOrBlank()) {
                if (requests.retryExpired(error?.httpCode())) requestVideo(height) else unavailable()
            } else {
                val selection = selectVideoHeight(height, stream.availableVideoHeights)?.takeIf { it == stream.videoHeight }
                presentation.value = presentation.value.copy(available = stream.availableVideoHeights,
                    selected = selection, renderedHeight = null, firstFrame = false, buffering = true)
                try {
                    setSource(stream, player.currentPosition)
                    awaitFrame()
                } catch (_: IllegalArgumentException) {
                    unavailable()
                }
            }
        }
    }

    private fun awaitFrame() {
        frameTimeout?.cancel()
        frameTimeout = scope.launch {
            delay(12_000)
            if (!presentation.value.firstFrame && requests.enabled) unavailable()
        }
    }

    private fun unavailable() {
        requests.cancelPending()
        frameTimeout?.cancel()
        if (merged != null) {
            if (player.playerError != null || player.playbackState == Player.STATE_BUFFERING) {
                setSource(null, player.currentPosition)
            } else enableVideo(false)
        }
        presentation.value = presentation.value.copy(firstFrame = false, renderedHeight = null,
            buffering = false, failure = "Video unavailable · Audio only")
    }

    override fun onRenderedFirstFrame() {
        if (!requests.enabled || merged == null || presentation.value.failure != null) return
        frameTimeout?.cancel()
        val size = player.videoSize
        presentation.value = presentation.value.copy(firstFrame = true, buffering = false,
            renderedHeight = size.height.takeIf { it > 0 } ?: player.videoFormat?.height?.takeIf { it > 0 })
        onVideoSizeChanged(size)
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (videoSize.width <= 0 || videoSize.height <= 0 || !requests.enabled) return
        val current = presentation.value
        presentation.value = current.copy(aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height,
            renderedHeight = videoSize.height.takeIf { current.firstFrame })
    }

    private fun Throwable.httpCode(): Int? = generateSequence(this) { it.cause }.firstNotNullOfOrNull {
        when (it) {
            is HttpDataSource.InvalidResponseCodeException -> it.responseCode
            is io.ktor.client.plugins.ResponseException -> it.response.status.value
            else -> null
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        if (closed) return
        val head = player.currentPosition.coerceAtLeast(0)
        val code = error.httpCode()
        if (merged != null) {
            frameTimeout?.cancel()
            requests.cancelPending()
            val selection = presentation.value.selected
            presentation.value = presentation.value.copy(firstFrame = false, renderedHeight = null)
            setSource(null, head)
            if (requests.retryExpired(code)) requestVideo(selection) else unavailable()
        } else if (!audioRefreshUsed && (code == 403 || code == 410)) {
            audioRefreshUsed = true
            refreshingAudio = true
            requests.cancelPending()
            scope.launch {
                try {
                    YtmStreamResolver.forget(videoId)
                    audio = withTimeoutOrNull(20_000) { YtmStreamResolver.extract(app, videoId) }
                        ?: throw IOException("Audio URL expired")
                    ensureActive()
                    refreshingAudio = false
                    setSource(null, head)
                    if (requests.enabled) requestVideo(presentation.value.selected)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failAudio(error) }
            }
        } else failAudio(error)
    }

    private fun failAudio(error: PlaybackException) {
        refreshingAudio = false
        requests.cancelPending()
        diagnostics.value = diagnostics.value.copy(detail = "Media3 audio: " + error.errorCodeName)
        playbackState.value = EngineState.Error
        opening?.completeExceptionally(error)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (closed || player.playerError != null || refreshingAudio) return
        if (player.playbackState == Player.STATE_READY) opening?.complete(Unit)
        if (merged != null && requests.enabled && presentation.value.firstFrame) {
            presentation.value = presentation.value.copy(buffering = player.playbackState == Player.STATE_BUFFERING)
        }
        update()
    }

    private fun update() {
        if (closed || player.playerError != null || refreshingAudio) return
        val format = player.audioFormat
        val previous = diagnostics.value.source
        val rate = format?.sampleRate?.takeIf { it > 0 } ?: previous?.sampleRate ?: 0
        val duration = player.duration.takeIf { it > 0 } ?: progress.value.durationMs
        val current = player.currentPosition.coerceAtLeast(0)
        progress.value = PlaybackProgress(actualPlaybackFrame = current * rate / 1000,
            totalFrames = duration * rate / 1000, positionMs = current, durationMs = duration,
            seekGeneration = progress.value.seekGeneration, isSeekable = player.isCurrentMediaItemSeekable)
        playbackState.value = when {
            player.playbackState == Player.STATE_ENDED -> EngineState.Stopped
            player.isPlaying -> EngineState.Playing
            started && !player.playWhenReady -> EngineState.Paused
            else -> EngineState.Prepared
        }
        val kbps = format?.averageBitrate?.takeIf { it > 0 }?.div(1000) ?: audio.kbps.takeIf { it > 0 }
        if (kbps != presentation.value.audioKbps) presentation.value = presentation.value.copy(audioKbps = kbps)
        val source = SourceStreamInfo(rate, null, format?.channelCount?.takeIf { it > 0 } ?: previous?.channels ?: 0,
            duration * rate / 1000, format?.sampleMimeType ?: previous?.mimeType ?: audio.mimeType.substringBefore(';'))
        diagnostics.value = diagnostics.value.copy(source = source, progress = progress.value)
    }

    override fun refreshRoute() {
        if (closed) return
        val (client, route) = renderers.route()
        diagnostics.value = diagnostics.value.copy(clientStream = client, platformRoute = route,
            sourceScheme = "ytm", detail = "Music video · Standard Media3 audio · Not Direct USB UAC")
    }

    override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> {
        val ready = CompletableDeferred<Unit>()
        opening = ready
        return try {
            setSource(null, 0)
            withTimeoutOrNull(25_000) { ready.await() } ?: throw IOException("Media3 audio startup timed out")
            update()
            refreshRoute()
            scope.launch {
                var ticks = 0
                while (isActive) {
                    delay(100)
                    if (player.isPlaying) {
                        update()
                        if (ticks++ % 10 == 0) refreshRoute()
                    }
                }
            }
            Result.success(requireNotNull(diagnostics.value.source))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
        finally { opening = null }
    }

    override fun play() { started = true; player.play() }
    override fun resume() = play()
    override fun pause() = player.pause()
    override fun stop() { player.stop(); playbackState.value = EngineState.Stopped }
    override suspend fun seekToMs(positionMs: Long): Result<Unit> = runCatching {
        check(!closed && player.isCurrentMediaItemSeekable) { "Stream not seekable" }
        player.seekTo(positionMs.coerceIn(0, progress.value.durationMs))
        progress.value = progress.value.copy(seekGeneration = progress.value.seekGeneration + 1)
        update()
    }
    override suspend fun setNextTrack(uri: Uri?) = if (uri == null) Result.success(SourceStreamInfo())
        else Result.failure(IllegalArgumentException("Music videos open on demand"))

    override fun close() {
        if (closed) return
        merged = null
        surface?.let(::detach)
        closed = true
        scope.cancel()
        player.removeListener(this)
        player.release()
        playbackState.value = EngineState.Stopped
    }
}
