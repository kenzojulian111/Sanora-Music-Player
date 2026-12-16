package com.sonora.core.audio

import android.content.Context
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import com.sonora.audio.HardwareAudioProfiler
import com.sonora.audio.HardwareDeviceClass
import com.sonora.audio.MixerMode
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * PCM bridge engine for streamed sources that libFLAC cannot decode
 * (YouTube Music / addon AAC, Opus, MP3): MediaCodec decodes to PCM16,
 * which is fed into the same native ring, DSP, and output negotiation
 * (AAudio Exclusive / Direct PCM, source-rate only, optional mixer-free
 * strictness) as native FLAC. Seek restarts the extractor at the target
 * and flushes the native ring; there is no queued-next-track support, so
 * the coordinator's sequential handoff opens the next track here.
 */
class MediaCodecPcmEngine(context: Context) : SonoraPlaybackEngine, FrameSeekable {
    private companion object { val generations = AtomicLong() }

    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sync = Any()
    private val state = MutableStateFlow(EngineState.Idle)
    private val position = MutableStateFlow(PlaybackProgress())
    private val signal = MutableStateFlow(AudioSignalPathDiagnostics())
    private val events = MutableSharedFlow<TrackTransitionEvent>(extraBufferCapacity = 4)
    override val playbackState = state.asStateFlow()
    override val progress = position.asStateFlow()
    override val diagnostics = signal.asStateFlow()
    override val transitions = events.asSharedFlow()

    private var extractor: MediaExtractor? = null
    private var codec: MediaCodec? = null
    private var decodeThread: Thread? = null
    @Volatile private var stopDecode = false
    private var direct: DirectPcmAudioOutput? = null
    private var plan: StreamPlan? = null
    private var backend = OutputBackend.Auto
    private var opened = false
    private var token = 0L
    private var generation = 0L
    private var sourceInfo = SourceStreamInfo()
    private var streamMime: String? = null
    private var sourceScheme: String? = null
    private lateinit var profile: com.sonora.audio.HardwareProfile
    private lateinit var settings: DeviceSettings
    private var gain = 1.0
    private val eqProfiles = EqProfiles(appContext)
    private var eqRevision = -1L
    private var eqSlot: Int? = null
    private var activeDeviceId: Int? = null
    private var trace: NegotiationTrace? = null

    private var streamHeaders: Map<String, String> = emptyMap()
    fun setStreamHeaders(headers: Map<String, String>) { streamHeaders = headers }
    private var nextMimeType: String? = null
    fun setNextMimeType(mimeType: String?) { nextMimeType = mimeType }

    override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> =
        withContext(Dispatchers.IO) {
            synchronized(sync) {
                try {
                    releaseLocked()
                    this@MediaCodecPcmEngine.backend = backend
                    sourceScheme = uri.scheme
                    val url = uri.toString()
                    val ex = MediaExtractor()
                    if (streamHeaders.isNotEmpty()) ex.setDataSource(url, streamHeaders) else ex.setDataSource(url)
                    var trackIndex = -1
                    var format: MediaFormat? = null
                    for (i in 0 until ex.trackCount) {
                        val f = ex.getTrackFormat(i)
                        if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { trackIndex = i; format = f; break }
                    }
                    require(trackIndex >= 0 && format != null) { "No audio track in stream" }
                    ex.selectTrack(trackIndex)
                    val mime = format!!.getString(MediaFormat.KEY_MIME)!!
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    require(rate > 0 && channels in 1..2) { "Unsupported PCM layout $rate Hz / $channels ch" }
                    val totalFrames = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        format.getLong(MediaFormat.KEY_DURATION) * rate / 1_000_000L
                    } else 0L
                    streamMime = nextMimeType ?: mime
                    sourceInfo = SourceStreamInfo(rate, 16, channels, totalFrames, streamMime)
                    check(NativeEngine.openPcm(rate, channels, totalFrames)) { NativeEngine.report() }
                    val dec = MediaCodec.createDecoderByType(mime)
                    dec.configure(format, null, null, 0)
                    dec.start()
                    extractor = ex
                    codec = dec
                    profile = HardwareAudioProfiler.inspect(audio)
                    settings = DeviceAudioProfileStore(appContext).load(profile)
                    gain = 1.0
                    generation = generations.incrementAndGet()
                    trace = NegotiationTrace(generation, RoutePhase.ROUTE_DETECTED)
                    signal.value = AudioSignalPathDiagnostics(negotiation = trace)
                    opened = true
                    startDecodeThread()
                    refreshLocked()
                    check(state.value != EngineState.Error) { signal.value.detail.ifBlank { "PCM bridge open failed" } }
                    Result.success(sourceInfo)
                } catch (e: CancellationException) {
                    releaseLocked()
                    throw e
                } catch (e: Throwable) {
                    releaseLocked()
                    state.value = EngineState.Error
                    signal.value = signal.value.copy(detail = e.message ?: "PCM bridge open failed")
                    Result.failure(e)
                }
            }
        }

    override suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo> =
        Result.failure(IllegalStateException("PCM bridge opens the next track sequentially"))

    private fun startDecodeThread() {
        stopDecode = false
        val ex = extractor ?: return
        val dec = codec ?: return
        decodeThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            try {
                val info = MediaCodec.BufferInfo()
                var inputEos = false
                while (!stopDecode) {
                    if (!inputEos) {
                        val inIndex = dec.dequeueInputBuffer(10_000)
                        when {
                            inIndex >= 0 -> {
                                val buf = dec.getInputBuffer(inIndex)!!
                                val n = ex.readSampleData(buf, 0)
                                if (n < 0) {
                                    dec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputEos = true
                                } else {
                                    dec.queueInputBuffer(inIndex, 0, n, ex.sampleTime, 0)
                                    ex.advance()
                                }
                            }
                            inIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        }
                    }
                    val outIndex = dec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = dec.outputFormat
                            val r = runCatching { f.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(0)
                            val c = runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(0)
                            if (r != sourceInfo.sampleRate || c != sourceInfo.channels) {
                                NativeEngine.pcmFail()
                                break
                            }
                        }
                        outIndex >= 0 -> {
                            val buf = dec.getOutputBuffer(outIndex)!!
                            if (info.size > 0) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                val written = NativeEngine.writePcm(buf.slice()) // JNI reads from address 0; slice at the valid-data offset
                                if (written < 0 && !stopDecode) { NativeEngine.pcmFail(); dec.releaseOutputBuffer(outIndex, false); break }
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            dec.releaseOutputBuffer(outIndex, false)
                            if (eos) { NativeEngine.pcmEof(); break }
                        }
                    }
                }
            } catch (e: Throwable) {
                if (!stopDecode) runCatching { NativeEngine.pcmFail() }
            }
        }, "SonoraPcmDecode").also { it.start() }
    }

    private fun startOutput() {
        val info = sourceInfo
        val fast = false
        val candidates = StreamNegotiator.plans(info, profile, backend, android.os.Build.VERSION.SDK_INT, settings.locked)
        plan = negotiateOutput(candidates, generation, false, settings.mixerFree, { t ->
            trace = t
            signal.value = signal.value.copy(negotiation = t, fallbackReason = t.fallbackReason)
        }) { candidate, shared, record ->
            val oboe = candidate.backend == OutputBackend.AAudio
            checkNativeOpen(NativeEngine.configureOutput(candidate.encoding, candidate.rate, oboe, shared, fast, gain, settings.dither && !settings.locked), oboe && !shared)
            try {
                if (oboe) {
                    val snapshot = NativeEngine.nativeSnapshot()
                    if (snapshot.state == EngineState.Error || snapshot.client.actualRate == null) {
                        throw OutputRejected(OpenFailure.DEVICE_DISCONNECTED, snapshot.detail)
                    }
                    snapshot.client
                } else {
                    startDirect(candidate, record)
                    checkNotNull(direct).clientInfo()
                }
            } catch (e: Exception) {
                token++
                direct?.stop(); direct = null
                throw e
            }
        }
        trace = trace?.copy(phase = RoutePhase.ACTIVE)
    }

    private fun startDirect(candidate: StreamPlan, record: (MixerRequest) -> Unit) {
        direct = DirectPcmAudioOutput(audio) { reason ->
            scope.launch { synchronized(sync) { if (opened) { state.value = if (reason.contains("error")) EngineState.Error else EngineState.Stopped; refreshLocked() } } }
        }
        direct!!.start(candidate, profile.deviceId, profile.framesPerBurst, record)
    }

    override fun play() {
        synchronized(sync) {
            if (!opened || state.value == EngineState.Playing || state.value == EngineState.Draining) return
            try {
                if (plan == null) startOutput() else {
                    check(NativeEngine.nativeResume() == 0) { "Native resume failed" }
                    direct?.resumeFeeder()
                }
            } catch (e: Exception) {
                state.value = EngineState.Error
                signal.value = signal.value.copy(detail = e.message ?: "PCM bridge output failed")
                releaseLocked()
                return
            }
            refreshLocked()
        }
    }

    override fun pause() {
        synchronized(sync) {
            if (!opened) return
            direct?.pauseFeeder()
            NativeEngine.nativePause()
            refreshLocked()
        }
    }

    override fun resume() = play()

    override suspend fun seekToMs(positionMs: Long): Result<Unit> = withContext(Dispatchers.IO) {
        synchronized(sync) {
            try {
                check(opened) { "No open source" }
                val rate = sourceInfo.sampleRate
                val targetMs = positionMs.coerceAtLeast(0)
                val targetFrame = targetMs * rate / 1000
                val wasPlaying = state.value == EngineState.Playing || state.value == EngineState.Draining
                stopDecode = true
                direct?.pauseFeeder()
                val result = NativeEngine.pcmSeek(targetFrame)
                check(result == 0) { "PCM seek failed ($result)" }
                decodeThread?.join(2_000)
                decodeThread = null
                extractor?.seekTo(targetMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                runCatching { codec?.flush() }
                direct?.flushForSeek()
                startDecodeThread()
                if (wasPlaying) {
                    check(NativeEngine.nativeResume() == 0) { "Native resume after seek failed" }
                    direct?.resumeFeeder()
                }
                refreshLocked()
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    override suspend fun seekToFrame(frame: Long): Result<Unit> {
        val rate = sourceInfo.sampleRate
        return if (rate > 0) seekToMs(frame * 1000 / rate) else Result.failure(IllegalStateException("Missing source rate"))
    }

    override suspend fun pauseForRouteChange(): PlaybackProgress {
        return synchronized(sync) {
            direct?.pauseFeeder()
            if (opened) NativeEngine.nativePause()
            refreshLocked()
            position.value
        }
    }

    override fun stop() {
        synchronized(sync) {
            releaseLocked()
            state.value = EngineState.Stopped
        }
    }

    override fun close() {
        synchronized(sync) { releaseLocked() }
        scope.cancel()
    }

    override fun refreshRoute() {
        synchronized(sync) {
            if (!opened) return
            val newProfile = HardwareAudioProfiler.inspect(audio)
            if (newProfile.deviceId == profile.deviceId) {
                profile = newProfile
                settings = DeviceAudioProfileStore(appContext).load(profile)
                refreshLocked()
                return
            }
            // Output device changed: reopen the stream at the current head.
            val wasPlaying = state.value == EngineState.Playing || state.value == EngineState.Draining
            val ms = position.value.positionMs
            direct?.stop(); direct = null
            plan = null
            profile = newProfile
            settings = DeviceAudioProfileStore(appContext).load(profile)
            try {
                if (wasPlaying) startOutput()
            } catch (e: Exception) {
                state.value = EngineState.Error
                signal.value = signal.value.copy(detail = e.message ?: "PCM bridge route change failed")
                return
            }
            if (ms > 0) {
                // Reposition the decoder (restarting it at the head); the ring
                // is flushed by the seek, so earlier buffered audio is dropped
                // only across the route change itself.
                seekToMsBlocking(ms, wasPlaying)
            }
            refreshLocked()
        }
    }

    private fun seekToMsBlocking(ms: Long, wasPlaying: Boolean) {
        val rate = sourceInfo.sampleRate
        stopDecode = true
        val result = NativeEngine.pcmSeek(ms * rate / 1000)
        if (result != 0) return
        decodeThread?.join(2_000)
        decodeThread = null
        extractor?.seekTo(ms * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        runCatching { codec?.flush() }
        direct?.flushForSeek()
        startDecodeThread()
        if (wasPlaying) {
            NativeEngine.nativeResume()
            direct?.resumeFeeder()
        }
    }

    private fun refreshLocked() {
        if (!opened && extractor == null) { state.value = EngineState.Idle; return }
        val snapshot = runCatching { NativeEngine.nativeSnapshot() }.getOrNull() ?: return
        val src = snapshot.source.copy(mimeType = streamMime ?: snapshot.source.mimeType)
        sourceInfo = if (src.sampleRate > 0) src else sourceInfo
        position.value = snapshot.progress
        val client = when (plan?.backend) {
            OutputBackend.AAudio -> snapshot.client
            OutputBackend.DirectPcm -> direct?.clientInfo() ?: snapshot.client
            else -> snapshot.client
        }
        if (client.routedDeviceId != null && client.routedDeviceId != activeDeviceId) {
            activeDeviceId = client.routedDeviceId
            eqRevision = -1L
        }
        val revision = EqProfiles.revision.get()
        val rate = client.actualRate
        if (rate != null && revision != eqRevision) {
            val selected = profile.eqRoute?.takeUnless { settings.locked }?.let { eqProfiles.load(it) }?.takeIf { it.enabled }
            val packet = selected?.eq?.prepare(rate)?.packet() ?: doubleArrayOf(1.0, 1.0)
            if ((selected == null && eqSlot == null) || NativeEngine.setEq(rate, packet)) {
                eqRevision = revision
                eqSlot = selected?.slot
            }
        }
        val route = com.sonora.core.audio.PlatformRouteInfo(
            devices = audio.routeInfo().devices,
            primaryRateHint = audio.routeInfo().primaryRateHint,
            reportedHardwareRate = snapshot.hardwareRate,
            reportedHardwareFormat = snapshot.hardwareFormat,
            reportedHardwareChannels = snapshot.hardwareChannels,
            tier = plan?.tier, bitPerfect = direct?.perfect == true, candidateName = profile.displayName,
            settings = settings, gain = gain, profile = profile,
            eqSlot = eqSlot,
        )
        val observableClient = client.copy(wiredDirectProfile = plan?.let { selected ->
            selected.backend == OutputBackend.DirectPcm && client.routedDeviceId == profile.deviceId &&
                profile.mediaPolicyMatch && profile.deviceClass in listOf(HardwareDeviceClass.WIRED_ANALOG, HardwareDeviceClass.HI_RES_WIRED_OR_DAP) &&
                MixerMode(selected.rate, selected.encoding, if (client.actualChannels == 1) 4 else 12) in profile.directModes
        } == true)
        signal.value = AudioSignalPathDiagnostics(
            source = src, clientStream = observableClient, platformRoute = route,
            xrunCount = snapshot.xrunCount, starvationCount = snapshot.starvationCount,
            decodeErrorCount = snapshot.decodeErrorCount,
            fallbackReason = signal.value.fallbackReason,
            detail = snapshot.detail + if (direct != null) "\n" + DirectPcmAudioOutput.diagnostics else "",
            negotiation = trace, progress = snapshot.progress, pipeline = snapshot.pipeline,
            sourceScheme = sourceScheme,
        )
        state.value = snapshot.state
    }

    private fun releaseLocked() {
        token++
        stopDecode = true
        direct?.stop()
        direct = null
        runCatching { NativeEngine.stop() }
        decodeThread?.join(2_000)
        decodeThread = null
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { extractor?.release() }
        extractor = null
        plan = null
        opened = false
        eqSlot = null
        eqRevision = -1L
    }
}
