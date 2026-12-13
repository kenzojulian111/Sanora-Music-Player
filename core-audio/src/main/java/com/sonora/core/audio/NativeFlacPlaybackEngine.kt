package com.sonora.core.audio

import android.content.Context
import com.sonora.audio.HardwareAudioProfiler
import com.sonora.audio.HardwareProfile
import android.media.AudioManager
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One native owner per process. The hosting service owns all system playback policy. */
class NativeFlacPlaybackEngine(
    context: Context,
    private val forceShared: Boolean = false,
    private val forceDirect: Boolean = false,
    private val lowLatency: Boolean = false,
) : SonoraPlaybackEngine {
    private companion object {
        val ownership = Any()
        var occupied = false
    }
    private val context = context.applicationContext
    private val audio = this.context.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val state = MutableStateFlow(EngineState.Idle)
    private val position = MutableStateFlow(PlaybackProgress())
    private val signal = MutableStateFlow(AudioSignalPathDiagnostics())
    private val events = MutableSharedFlow<TrackTransitionEvent>(extraBufferCapacity = 4)
    override val playbackState = state.asStateFlow()
    override val progress = position.asStateFlow()
    override val diagnostics = signal.asStateFlow()
    override val transitions = events.asSharedFlow()
    private var nextUri: Uri? = null
    private var nextInfo: SourceStreamInfo? = null
    private var direct: DirectPcmAudioOutput? = null
    private var backend = OutputBackend.Auto
    private var plan:StreamPlan?=null
    private lateinit var settings:DeviceSettings
    private var gain=1.0
    private lateinit var profile:HardwareProfile
    private var route=PlatformRouteInfo()
    private var automaticFallbackReason: String? = null
    private var source: SourceStreamInfo? = null
    private var opened = false
    private var ownsNative = false
    private var closed = false
    private var token = 0L

    init {
        scope.launch {
            while (isActive) {
                delay(100)
                lock.withLock {
                    if (opened) try { refresh() } catch (e: Exception) { fail(e) }
                }
            }
        }
    }

    private fun release() {
        token++
        nextUri = null
        nextInfo = null
        // Join the only managed PCM consumer before the decoder or bound buffer can be reset.
        direct?.stop()
        direct = null
        if (ownsNative) {
            NativeEngine.stop()
            synchronized(ownership) { occupied = false }
            ownsNative = false
        }
        opened = false
    }

    private fun fail(error: Exception) {
        release()
        state.value = EngineState.Error
        signal.value = signal.value.copy(detail = error.message ?: "Native control failed")
    }

    override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                check(!closed) { "Engine is closed" }
                release()
                synchronized(ownership) {
                    check(!occupied) { "Another native engine owns the process output" }
                    occupied = true
                    ownsNative = true
                }
                position.value = PlaybackProgress()
                signal.value = AudioSignalPathDiagnostics()
                source = null
                this@NativeFlacPlaybackEngine.backend = backend
                automaticFallbackReason = null
                context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                    check(NativeEngine.openDirect(fd.fd)) { NativeEngine.report() }
                    plan=null
                    profile=HardwareAudioProfiler.inspect(audio)
                    settings=DeviceAudioProfileStore(context).load(profile)
                    gain=if(settings.locked || settings.mode==ReplayGainMode.Off) 1.0 else runCatching {
                        context.contentResolver.openInputStream(uri)?.use {settings.gain(FlacMetadataReader.read(it).tags)}
                    }.getOrNull() ?: 1.0
                    route=audio.routeInfo()
                } ?: error("Cannot open source")
                opened = true
                refresh()
                check(state.value != EngineState.Error) { signal.value.detail }
                Result.success(requireNotNull(source))
            } catch (e: CancellationException) {
                release()
                throw e
            } catch (e: Exception) {
                fail(e)
                Result.failure(e)
            }
        }
    }

    override suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                check(!closed && opened)
                if (uri == null) {
                    check(nextUri == null || NativeEngine.nativeCancelNext()) { "Next track PCM is already buffered" }
                    nextUri = null
                    nextInfo = null
                    return@runCatching requireNotNull(source)
                }
                check(nextUri == null)
                check(settings.locked || settings.mode==ReplayGainMode.Off) { "Reopen to update ReplayGain" }
                val metadata = context.contentResolver.openInputStream(uri)?.use(FlacMetadataReader::read)?.source
                    ?: error("Cannot read next source")
                check(metadata.sampleRate == source?.sampleRate && metadata.channels == source?.channels && metadata.bitsPerSample == source?.bitsPerSample) {
                    "Format change requires endpoint reconfiguration"
                }
                check(direct?.actualEncoding != 21 || (metadata.bitsPerSample ?: 32) <= 24) { "Next precision requires I32 endpoint" }
                context.contentResolver.openFileDescriptor(uri, "r")?.use {
                    check(NativeEngine.nativeSetNextTrack(it.fd) == 0) { "Next track could not be committed before decoder EOF" }
                } ?: error("Cannot open next source")
                nextUri = uri
                nextInfo = metadata
                metadata
            }
        }
    }

    private fun command(block: () -> Unit) {
        scope.launch {
            lock.withLock {
                if (!closed) try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e) }
            }
        }
    }

    private fun startOutput() {
        val info=requireNotNull(source)
        val attempts=StreamNegotiator.plans(info,profile,backend,android.os.Build.VERSION.SDK_INT,settings.locked)
        var last:Exception?=null
        for(candidate in attempts) {
            if(forceDirect && candidate.encoding!=22) continue
            val oboe=candidate.backend==OutputBackend.AAudio
            if(!NativeEngine.configureOutput(candidate.encoding,candidate.rate,oboe,forceShared,lowLatency && profile.deviceClass.ordinal>1,gain)) continue
            try {
                if(oboe) check(NativeEngine.nativeResume()==0) else startDirect(candidate)
                plan=candidate
                automaticFallbackReason=last?.message
                return
            } catch(e:Exception) {
                direct?.stop();direct=null
                last=e
                if(NativeEngine.nativeGetState()==EngineState.Error.ordinal) throw e
            }
        }
        throw last ?: IllegalStateException("No compatible PCM output")
    }
    private fun startDirect(candidate:StreamPlan) {
            val active = token
            direct = DirectPcmAudioOutput(audio) { reason ->
                scope.launch {
                    lock.withLock {
                        if (token == active && opened) {
                            refresh()
                            release()
                            state.value = if (reason.contains("error")) EngineState.Error else EngineState.Stopped
                            signal.value = signal.value.copy(detail = signal.value.detail + "\n" + reason)
                        }
                    }
                }
            }
            direct!!.start(candidate,profile.deviceId,profile.framesPerBurst)
    }
    override fun play() = command {
        if (!opened || state.value == EngineState.Playing || state.value == EngineState.Draining) return@command
        if (plan==null) startOutput() else {
            check(NativeEngine.nativeResume() == 0) { "Native resume failed" }
            direct?.resumeFeeder()
        }
        refresh()
    }

    override fun pause() = command {
        if (opened && state.value in listOf(EngineState.Playing, EngineState.Draining)) {
            direct?.pauseFeeder()
            check(NativeEngine.nativePause() == 0) { "Native pause failed" }
            refresh()
        }
    }
    override fun resume() = play()

    override suspend fun seekToMs(positionMs: Long): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock {
            val info = source
            val target = when {
                info == null -> 0
                positionMs >= info.durationMs -> info.totalSamples
                else -> positionMs.coerceAtLeast(0) * info.sampleRate / 1000
            }
            seekLocked(target)
        }
    }
    suspend fun seekToFrame(frame: Long): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock { seekLocked(frame) }
    }
    private fun seekLocked(frame: Long): Result<Unit> = runCatching {
        check(!closed && opened) { "No open source" }
        check(NativeEngine.nativeCanSeek() == 0) { "Source cannot seek or has a committed next track" }
        val playing = state.value in listOf(EngineState.Playing, EngineState.Draining)
        direct?.let {
            it.pauseFeeder()
            if (playing) check(NativeEngine.nativePause() == 0)
            it.flushForSeek()
        }
        check(NativeEngine.nativeSeekToFrame(frame.coerceIn(0, source!!.totalSamples)) == 0) { "Native seek failed" }
        if (playing && direct != null) {
            check(NativeEngine.nativeResume() == 0)
            direct?.resumeFeeder()
        }
        refresh()
    }.onFailure { if (opened) refresh() }

    override fun stop() = command {
        if (opened) refresh()
        release()
        state.value = EngineState.Stopped
    }
    override fun close() {
        runBlocking(Dispatchers.IO) {
            lock.withLock {
                if (!closed) {
                    release()
                    closed = true
                    state.value = EngineState.Stopped
                }
            }
        }
        scope.cancel()
    }
    override fun refreshRoute() = command {
        route=audio.routeInfo()
        if (opened) refresh() else signal.value = signal.value.copy(platformRoute = route)
    }

    private fun refresh() {
        direct?.refreshDiagnostics()
        val snapshot = NativeEngine.nativeSnapshot()
        source = snapshot.source
        if (nextUri != null && snapshot.progress.seekGeneration > position.value.seekGeneration) {
            events.tryEmit(TrackTransitionEvent(nextUri!!, true, snapshot.progress.seekGeneration))
            nextUri = null
            nextInfo = null
        }
        position.value = snapshot.progress
        val route = route.copy(
            tier=plan?.tier,bitPerfect=direct?.perfect==true, candidateName=profile.displayName,settings=settings,gain=gain,
            reportedHardwareRate = snapshot.hardwareRate,
            reportedHardwareFormat = snapshot.hardwareFormat,
            reportedHardwareChannels = snapshot.hardwareChannels,
        )
        val client = if (plan?.backend != OutputBackend.AAudio) {
            direct?.clientInfo() ?: ClientStreamInfo("AudioTrack", requestedRate = source?.sampleRate, requestedChannels = source?.channels)
        } else snapshot.client.copy(requestedEncoding=snapshot.client.actualEncoding)
        // Preserve the last observable output configuration when EOF closes Oboe during polling.
        val observableClient = if (client.actualRate == null && signal.value.clientStream.actualRate != null) signal.value.clientStream else client
        signal.value = AudioSignalPathDiagnostics(
            source, observableClient, route,
            direct?.underruns ?: snapshot.xrunCount, snapshot.starvationCount, snapshot.decodeErrorCount,
            automaticFallbackReason ?: snapshot.fallbackReason,
            snapshot.detail + if (direct != null) "\n" + DirectPcmAudioOutput.diagnostics else "",
        )
        state.value = snapshot.state
        if (state.value in listOf(EngineState.Stopped, EngineState.Error)) release()
    }
}
