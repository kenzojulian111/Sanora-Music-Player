@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.core.audio

import android.content.Context
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.os.Looper
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.sonora.audio.HardwareAudioProfiler
import com.sonora.audio.HardwareProfile
import java.lang.ref.WeakReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Decodes through Media3. Focus, noisy-route policy and notifications belong to the service. */
class Media3FallbackEngine(context: Context) : SonoraPlaybackEngine {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val processor = SonoraDspAudioProcessor()

    // Media3 creates the sink on its playback thread. Publish one coherent
    // request/track pair; decoder metadata is never an output observation.
    private class Output(val config: AudioSink.AudioTrackConfig, track: AudioTrack) {
        val track = WeakReference(track)
    }
    @Volatile private var output: Output? = null
    private var observedProfile: HardwareProfile? = null
    private var observedRouteId: Int? = null

    // Route-aware DSP state, refreshed on open / route change (not per poll).
    @Volatile private var routeProfile: HardwareProfile? = null
    @Volatile private var routeSettings: DeviceSettings? = null
    @Volatile private var routeSelection: EqSelection? = null
    @Volatile private var routeGain: Double = 1.0

    /**
     * Applies the same per-device EQ profiles and ReplayGain policy as the
     * native FLAC engine to this Media3 path, so streamed/non-FLAC sources
     * (YouTube Music, addons, forced fallback) are shaped by Sonora's DSP
     * instead of bypassing it. Pure FLAC lock disables both, matching native.
     * ReplayGain tags are read where available (local FLAC forced through
     * Media3); streams without tags simply stay at unity gain.
     */
    private suspend fun refreshProcessing(sourceUri: Uri?) = withContext(Dispatchers.IO) {
        val profile = HardwareAudioProfiler.inspect(audio)
        val settings = DeviceAudioProfileStore(appContext).load(profile)
        val selection = if (!settings.locked) profile.eqRoute?.let { EqProfiles(appContext).load(it) } ?: EqSelection() else EqSelection()
        val gain = if (settings.locked || settings.mode == ReplayGainMode.Off) 1.0 else {
            val tags = if (sourceUri != null && (sourceUri.scheme == "file" || sourceUri.scheme == "content")) {
                runCatching {
                    appContext.contentResolver.openInputStream(sourceUri)?.use { FlacMetadataReader.read(it).tags }
                }.getOrNull().orEmpty()
            } else emptyMap()
            settings.gain(tags)
        }
        routeProfile = profile
        routeSettings = settings
        routeSelection = selection
        routeGain = gain
        processor.setProcessing(if (selection.enabled) selection.eq else Equalizer(), gain)
    }
    private val renderers = object : DefaultRenderersFactory(context.applicationContext) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean) =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(processor))
                .setAudioTrackProvider { config, attributes, session, ctx ->
                    DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, session, ctx)
                        .also { output = Output(config, it) }
                }
                .build()
    }
    /**
     * Headers a minted stream URL must be fetched with (the identity of the
     * client that minted it). The factory copies the map into its own
     * RequestProperties, which every data source snapshots at open(), so
     * updating the factory here is what actually sends the headers.
     */
    private val httpDataSourceFactory = DefaultHttpDataSource.Factory()
        .setAllowCrossProtocolRedirects(true)
    fun setStreamHeaders(headers: Map<String, String>) {
        httpDataSourceFactory.setDefaultRequestProperties(headers)
    }
    /** Explicit container mime for the next [open], for extensionless manifest URLs (DASH/HLS). */
    private var nextMimeType: String? = null
    fun setNextMimeType(mimeType: String?) {
        nextMimeType = mimeType
    }
    private val mediaSourceFactory = DefaultMediaSourceFactory(context.applicationContext).setDataSourceFactory(
        DefaultDataSource.Factory(context.applicationContext, httpDataSourceFactory)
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
        val (client, routedDevice) = observeOutput()
        if (client.routedDeviceId != observedRouteId) {
            observedRouteId = client.routedDeviceId
            observedProfile = observedRouteId?.let { HardwareAudioProfiler.inspect(audio, it) }
        }
        val routes = audio.routeInfo()
        signal.value = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(rate, null, format?.channelCount?.takeIf { it > 0 } ?: 0, duration * rate / 1000, format?.sampleMimeType),
            clientStream = client,
            platformRoute = routes.copy(
                devices = (listOfNotNull(routedDevice) + routes.devices).distinctBy { it.id },
                profile = observedProfile ?: routeProfile, settings = routeSettings,
                eqSlot = routeSelection?.takeIf { it.enabled }?.slot, gain = routeGain,
            ),
            progress = position.value, sourceScheme = player.currentMediaItem?.localConfiguration?.uri?.scheme,
            fallbackReason = "Media3 selected for non-FLAC or explicit fallback",
            detail = player.playerError?.message ?: "Media3 ${processor.diagnostics()}. AudioTrack client observation; estimated position. HAL unknown.",
        )
    }

    /** AudioTrack readback describes the client stream, never the DAC/HAL rate. */
    private fun observeOutput(): Pair<ClientStreamInfo, RouteDevice?> {
        val unavailable = ClientStreamInfo(backend = "Media3 fallback") to null
        val current = output ?: return unavailable
        val track = current.track.get() ?: return unavailable
        return try {
            if (track.state != AudioTrack.STATE_INITIALIZED) return unavailable
            val device = track.routedDevice?.takeIf { it.isSink && it.id > 0 }?.toRouteDevice()
            ClientStreamInfo(
                backend = "Media3 fallback",
                requestedRate = current.config.sampleRate.takeIf { it > 0 },
                actualRate = track.sampleRate.takeIf { it > 0 },
                requestedEncoding = encodingName(current.config.encoding),
                actualEncoding = encodingName(track.audioFormat),
                channels = track.channelCount.takeIf { it > 0 },
                sessionId = track.audioSessionId.takeIf { it > 0 },
                routedDeviceId = device?.id,
                outputDeviceName = device?.name,
                streamState = when (track.playState) {
                    AudioTrack.PLAYSTATE_PLAYING -> "Playing"
                    AudioTrack.PLAYSTATE_PAUSED -> "Paused"
                    else -> "Stopped"
                },
            ) to device
        } catch (_: RuntimeException) {
            // A seek or handoff can release the track during the readback.
            unavailable
        }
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
            output = null
            observedProfile = null
            observedRouteId = null
            player.clearMediaItems()
            player.playWhenReady = false
            nextUri = null
            started = false
            stopped = false
            generation = 0
            position.value = PlaybackProgress()
            signal.value = AudioSignalPathDiagnostics()
            state.value = EngineState.Prepared
            refreshProcessing(uri)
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
            output = null
            throw e
        } catch (e: Exception) {
            player.stop()
            output = null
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
    override fun stop() = command { player.stop(); output = null; stopped = true }
    override fun close() {
        runBlocking(Dispatchers.Main.immediate) {
            if (!closed) {
                closed = true
                scope.cancel()
                player.stop()
                player.release()
                output = null
                signal.value = signal.value.copy(clientStream = ClientStreamInfo(backend = "Media3 fallback", streamState = "Closed"))
                state.value = EngineState.Stopped
            }
        }
    }
    override fun refreshRoute() { scope.launch { refreshProcessing(player.currentMediaItem?.localConfiguration?.uri) } }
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
