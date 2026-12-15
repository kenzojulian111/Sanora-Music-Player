@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.core.audio

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Decodes through Media3. Focus, noisy-route policy and notifications belong to the service. */
class Media3FallbackEngine(context: Context) : SonoraPlaybackEngine {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val processor = SonoraDspAudioProcessor()
    private val renderers = object : DefaultRenderersFactory(context.applicationContext) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean) =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(processor))
                .build()
    }
    /**
     * Headers a minted stream URL must be fetched with (the identity of the
     * client that minted it). The coordinator sets these before [open]; the
     * map instance itself is handed to the HTTP data source factory, which
     * reads it when each media source is created at prepare time.
     */
    private val streamRequestProperties = mutableMapOf<String, String>()
    fun setStreamHeaders(headers: Map<String, String>) {
        streamRequestProperties.clear()
        streamRequestProperties.putAll(headers)
    }
    /** Explicit container mime for the next [open], for extensionless manifest URLs (DASH/HLS). */
    private var nextMimeType: String? = null
    fun setNextMimeType(mimeType: String?) {
        nextMimeType = mimeType
    }
    private val mediaSourceFactory = DefaultMediaSourceFactory(context.applicationContext).setDataSourceFactory(
        DefaultDataSource.Factory(
            context.applicationContext,
            DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(streamRequestProperties)
        )
    )
    private val player = ExoPlayer.Builder(context.applicationContext, renderers).setLooper(Looper.getMainLooper()).setMediaSourceFactory(mediaSourceFactory).build().apply {
        setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
        setHandleAudioBecomingNoisy(false)
    }
    private val state = MutableStateFlow(EngineState.Idle)
    private val position = MutableStateFlow(PlaybackProgress())
    private val signal = MutableStateFlow(AudioSignalPathDiagnostics())
    private val events = MutableSharedFlow<TrackTransitionEvent>(extraBufferCapacity = 4)
    override val playbackState = state.asStateFlow()
    override val progress = position.asStateFlow()
    override val diagnostics = signal.asStateFlow()
    override val transitions = events.asSharedFlow()
    private var nextUri: Uri? = null
    private var started = false
    private var stopped = false
    private var closed = false
    private var generation = 0L

    init {
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && nextUri != null) {
                    events.tryEmit(TrackTransitionEvent(nextUri!!, true, ++generation))
                    nextUri = null
                    if (player.currentMediaItemIndex > 0) player.removeMediaItems(0, player.currentMediaItemIndex)
                }
            }
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (!closed) update()
            }
            override fun onEvents(player: Player, events: Player.Events) { if (!closed) update() }
        })
        scope.launch { while (isActive) { update(); delay(100) } }
    }

    private fun update() {
        if (closed) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
        val format = player.audioFormat
        val rate = format?.sampleRate?.takeIf { it > 0 } ?: 0
        val current = player.currentPosition.coerceAtLeast(0)
        position.value = PlaybackProgress(
            actualPlaybackFrame = current * rate / 1000, totalFrames = duration * rate / 1000,
            positionMs = current, durationMs = duration, seekGeneration = generation,
            isSeekable = player.isCurrentMediaItemSeekable,
        )
        state.value = when {
            player.playerError != null -> EngineState.Error
            stopped || player.playbackState == Player.STATE_ENDED -> EngineState.Stopped
            player.isPlaying -> EngineState.Playing
            player.playbackState == Player.STATE_READY -> if (!started) EngineState.Prepared else if (player.playWhenReady) EngineState.Playing else EngineState.Paused
            player.playbackState == Player.STATE_BUFFERING -> EngineState.Prepared
            else -> EngineState.Idle
        }
        signal.value = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(rate, null, format?.channelCount?.takeIf { it > 0 } ?: 0, duration * rate / 1000, format?.sampleMimeType),
            clientStream = ClientStreamInfo("Media3 fallback", sessionId = player.audioSessionId.takeIf { it > 0 }),
            platformRoute = audio.routeInfo(),
            progress = position.value, sourceScheme = player.currentMediaItem?.localConfiguration?.uri?.scheme,
            fallbackReason = "Media3 selected for non-FLAC or explicit fallback",
            detail = player.playerError?.message ?: "Media3 ${processor.diagnostics()}. Estimated position. HAL unknown.",
        )
    }

    override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> = withContext(Dispatchers.Main.immediate) {
        check(!closed) { "Engine is closed" }
        val prepared = CompletableDeferred<Unit>()
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) prepared.complete(Unit)
            }
            override fun onPlayerError(error: PlaybackException) { prepared.completeExceptionally(error) }
        }
        try {
            player.stop()
            player.clearMediaItems()
            player.playWhenReady = false
            nextUri = null
            started = false
            stopped = false
            generation = 0
            position.value = PlaybackProgress()
            signal.value = AudioSignalPathDiagnostics()
            state.value = EngineState.Prepared
            player.addListener(listener)
            player.setMediaItem(
                if (nextMimeType != null) MediaItem.Builder().setUri(uri).setMimeType(nextMimeType).build()
                else MediaItem.fromUri(uri)
            )
            player.prepare()
            withTimeout(15_000) { prepared.await() }
            update()
            Result.success(requireNotNull(signal.value.source))
        } catch (e: CancellationException) {
            player.stop()
            throw e
        } catch (e: Exception) {
            player.stop()
            state.value = EngineState.Error
            signal.value = signal.value.copy(detail = e.message ?: "Media3 open failed")
            Result.failure(e)
        } finally { player.removeListener(listener) }
    }

    private fun command(block: () -> Unit) {
        scope.launch {
            if (!closed) try { block(); update() } catch (e: Exception) {
                state.value = EngineState.Error
                signal.value = signal.value.copy(detail = e.message ?: "Media3 control failed")
            }
        }
    }
    override fun play() = command { started = true; stopped = false; player.play() }
    override fun pause() = command { player.pause() }
    override fun resume() = play()
    override suspend fun seekToMs(positionMs: Long): Result<Unit> = withContext(Dispatchers.Main.immediate) {
        runCatching {
            check(!closed && player.isCurrentMediaItemSeekable) { "Source is not seekable" }
            player.seekTo(positionMs.coerceIn(0, position.value.durationMs))
            generation++
            update()
        }
    }
    override fun stop() = command { player.stop(); stopped = true }
    override fun close() {
        runBlocking(Dispatchers.Main.immediate) {
            if (!closed) {
                closed = true
                scope.cancel()
                player.stop()
                player.release()
                state.value = EngineState.Stopped
            }
        }
    }
    override fun refreshRoute() = command { }
    override suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo> = withContext(Dispatchers.Main.immediate) {
        runCatching {
            check(!closed)
            if (player.mediaItemCount > 1) player.removeMediaItems(1, player.mediaItemCount)
            nextUri = uri
            if (uri != null) player.addMediaItem(MediaItem.fromUri(uri))
            SourceStreamInfo()
        }
    }
}
