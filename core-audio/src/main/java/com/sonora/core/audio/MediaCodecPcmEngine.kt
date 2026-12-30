package com.sonora.core.audio

import android.content.Context
import android.media.AudioManager
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.sonora.audio.HardwareAudioProfiler
import com.sonora.audio.HardwareDeviceClass
import com.sonora.audio.MixerMode
import com.sonora.core.audio.usb.UsbAudioRuntime
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

/**
 * PCM bridge engine for lossy sources that libFLAC cannot decode (local
 * MP3/Opus/AAC and non-FLAC addons): MediaCodec decodes to PCM16, which is
 * fed into the same native ring and output selection as native FLAC. Raw
 * USB remains exclusive; Android Oboe output may be Shared when mixer-free
 * strictness is disabled. Codec PCM format is verified before JNI. Seek
 * restarts the extractor at the target and flushes the native ring; there
 * is no queued-next-track support, so the coordinator's sequential handoff
 * opens the next track here. YouTube Music does not use this engine (see
 * EngineCoordinator): its ranges have no usable seek cues for the bridge.
 */
class MediaCodecPcmEngine(context: Context) : SonoraPlaybackEngine, FrameSeekable {
    private companion object {
        val generations = AtomicLong()
        const val TAG = "SonoraPcmBridge"
        const val DECODE_STALL_MS = 15_000L
    }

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
    private var direct: PcmOutput? = null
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
    private var onStreamRefused: ((String) -> Unit)? = null
    /** Called with the stream URL when the server refuses it (401/403/410). */
    fun setStreamRefusedListener(listener: (String) -> Unit) { onStreamRefused = listener }
    private var nextMimeType: String? = null
    fun setNextMimeType(mimeType: String?) { nextMimeType = mimeType }

    private var remoteSource: RangeHttpMediaDataSource? = null
private var localFd: android.content.res.AssetFileDescriptor? = null
    private var currentUri: Uri? = null
    private val decodeGeneration = AtomicLong(0)
    @Volatile private var decodeFailed = false
    @Volatile private var discardUntilUs = -1L
    @Volatile private var lastDecodeWriteMs = 0L
    /** Newest slider target; older queued seeks return without doing work. */
    @Volatile private var latestSeekMs = -1L
    /** A seek paused the output; resume once the target is decoded and buffered. */
    @Volatile private var resumeAfterSeek = false
    private var seekResumeDeadlineMs = 0L
    private var lastStarvation = 0
    private var lastXruns = -1
    private var lastPollLogMs = 0L
    // Serialized command lane: transport calls (play/pause/refreshRoute) do
    // blocking AudioTrack/AAudio work and thread joins, and they are invoked
    // from the service main looper. They run here, in order, instead.
    private val commands = Channel<() -> Unit>(Channel.UNLIMITED)

    init {
        // Mirror the native FLAC engine's poll: progress, diagnostics and the
        // decode-stall watchdog only stay live if something refreshes them.
        scope.launch {
            while (isActive) {
                delay(100)
                synchronized(sync) {
                    if (opened) {
                        runCatching { refreshLocked() }
                        checkStallLocked()
                    }
                }
            }
        }
        scope.launch {
            for (block in commands) {
                try { synchronized(sync) { block() } }
                catch (e: CancellationException) { throw e }
                catch (t: Throwable) {
                    Log.w(TAG, "PCM bridge command failed", t)
                    state.value = EngineState.Error
                    signal.value = signal.value.copy(detail = t.message ?: "PCM bridge command failed")
                }
            }
        }
    }

    /**
     * Queues [block] on the engine's IO lane. The token captured now is
     * checked when it runs: a command that outlived its engine generation
     * (track changed, engine released) must not touch the new one.
     */
    private fun command(block: () -> Unit) {
        val at = token
        commands.trySend { if (token == at) block() }
    }

    private fun checkStallLocked() {
        if (state.value != EngineState.Playing) return
        val thread = decodeThread ?: return
        if (stopDecode || !thread.isAlive) return
        val idleMs = SystemClock.elapsedRealtime() - lastDecodeWriteMs
        if (idleMs <= DECODE_STALL_MS) return
        Log.w(TAG, "Decode stalled for ${idleMs}ms while Playing; failing the bridge")
        decodeFailed = true
        runCatching { NativeEngine.pcmFail() }
        signal.value = signal.value.copy(
            detail = "PCM bridge decode stalled; no frames for ${idleMs / 1000}s")
        state.value = EngineState.Error
    }

    override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> =
        withContext(Dispatchers.IO) {
            synchronized(sync) {
                try {
                    releaseLocked()
                    this@MediaCodecPcmEngine.backend = backend
                    sourceScheme = uri.scheme
                    currentUri = uri
                    val parts = createExtractorCodec(uri)
                    val partsAt = SystemClock.elapsedRealtime()
                    val ex = parts.extractor
                    val format = parts.format
                    val mime = parts.mime
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    require(rate > 0 && channels in 1..2) { "Unsupported PCM layout $rate Hz / $channels ch" }
                    val totalFrames = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        format.getLong(MediaFormat.KEY_DURATION) * rate / 1_000_000L
                    } else 0L
                    streamMime = nextMimeType ?: mime
                    sourceInfo = SourceStreamInfo(rate, 16, channels, totalFrames, streamMime)
                    // Own the native decoder before anything below can throw,
                    // so the catch's releaseLocked() actually releases it.
                    extractor = ex
                    codec = parts.codec
                    check(NativeEngine.openPcm(rate, channels, totalFrames)) { NativeEngine.report() }
                    val pcmAt = SystemClock.elapsedRealtime()
                    profile = HardwareAudioProfiler.inspect(audio)
                    settings = DeviceAudioProfileStore(appContext).load(profile)
                    gain = 1.0
                    generation = generations.incrementAndGet()
                    trace = NegotiationTrace(generation, RoutePhase.ROUTE_DETECTED)
                    signal.value = AudioSignalPathDiagnostics(negotiation = trace)
                    opened = true
                    lastStarvation = 0
                    lastXruns = -1
                    startDecodeThread()
                    // Buffer a little before the first play so a slow first
                    // ranged read cannot underrun the output immediately.
                    runCatching { NativeEngine.prefillPcm(700) }
                    Log.i(TAG, "open timing pcm=${pcmAt - partsAt} prefill=${SystemClock.elapsedRealtime() - pcmAt}ms")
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

    private class ExtractorParts(val extractor: MediaExtractor, val codec: MediaCodec, val format: MediaFormat, val mime: String)

    /**
     * Builds a fresh extractor+decoder for [uri], optionally pre-seeked.
     * Remote sources are fed through RangeHttpMediaDataSource (Media3-style
     * ranged reads); MediaExtractor's built-in HTTP source stalls on
     * bounded-range googlevideo streams. On failure everything created here
     * is released before the exception propagates.
     */
    private fun createExtractorCodec(uri: Uri, seekMs: Long = 0): ExtractorParts {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        val startedAt = SystemClock.elapsedRealtime()
        var at = startedAt
        fun mark(name: String) {
            val now = SystemClock.elapsedRealtime()
            Log.i(TAG, "extractor-phase $name=${now - at}ms total=${now - startedAt}ms")
            at = now
        }
        try {
            val url = uri.toString()
            val isRemote = uri.scheme == "http" || uri.scheme == "https"
            if (isRemote) {
                // No fallback to MediaExtractor's built-in HTTP source: it
                // stalls on googlevideo bounded ranges, and after an HTTP
                // refusal it only adds ~30 s before failing anyway.
                val rangeSource = RangeHttpMediaDataSource(url, streamHeaders) {
                    onStreamRefused?.invoke(url)
                }
                ex.setDataSource(rangeSource)
                remoteSource = rangeSource
            } else if (uri.scheme == "content") {
                // String-path setDataSource cannot open content providers
                // (MediaStore/SAF-download URIs); feed the extractor the
                // provider FD and keep it alive in localFd until release.
                val fd = requireNotNull(appContext.contentResolver.openAssetFileDescriptor(uri, "r")) { "Cannot open $uri" }
                localFd = fd
                if (fd.length > 0) ex.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                else ex.setDataSource(fd.fileDescriptor)
            } else if (streamHeaders.isNotEmpty()) ex.setDataSource(url, streamHeaders) else ex.setDataSource(url)
            mark("data-source")
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { trackIndex = i; format = f; break }
            }
            require(trackIndex >= 0 && format != null) { "No audio track in stream" }
            ex.selectTrack(trackIndex)
            val mime = format!!.getString(MediaFormat.KEY_MIME)!!
            mark("track")
            if (seekMs > 0) {
                // Matroska/WebM seeking in MediaExtractor is unusable here:
                // audio-only streams throw ("Did not locate the video track
                // for seeking") or block scanning clusters through binder
                // readAt calls. Skip seekTo for those mimes entirely;
                // restartDecodeAt arms timestamp discard, so decoding from
                // the start and dropping samples until the target lands
                // correctly (opus packets decode independently). MP4 keeps
                // the moov-indexed seekTo, with discard covering any
                // landing-before-target residue.
                val isMatroska = mime.contains("webm", true) || mime.contains("x-matroska", true) || mime.contains("opus", true)
                if (!isMatroska) {
                    runCatching { ex.seekTo(seekMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC) }
                        .onFailure { Log.w(TAG, "Extractor seek to ${seekMs}ms failed; will fast-forward by timestamp", it) }
                } else {
                    Log.i(TAG, "Skipping extractor seek for $mime; fast-forwarding by timestamp to ${seekMs}ms")
                }
            }
            requireLossyBridgeCodec(mime)
            val created = MediaCodec.createDecoderByType(mime)
            dec = created
            // JNI writePcm consumes signed interleaved PCM16 exclusively.
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            created.configure(format, null, null, 0)
            created.start()
            mark("codec")
            return ExtractorParts(ex, created, format, mime)
        } catch (e: Throwable) {
            runCatching { dec?.stop() }
            runCatching { dec?.release() }
            runCatching { ex.release() }
            runCatching { remoteSource?.close() }
            remoteSource = null
            runCatching { localFd?.close() }
            localFd = null
            throw e
        }
    }

    /**
     * Stops the current decode thread and recreates extractor+decoder at
     * [targetMs]. The old thread is generation-invalidated and its blocked
     * ranged read is interrupted by closing the live data source, so the
     * previous implementation's live-extractor seek (two threads racing one
     * MediaExtractor/codec) cannot recur.
     */
    private fun restartDecodeAt(targetMs: Long) {
        val uri = currentUri ?: error("No open source uri")
        stopDecode = true
        decodeGeneration.incrementAndGet()
        runCatching { remoteSource?.close() }
        releaseDecodeResourcesLocked(joinTimeoutMs = 1_500)
        remoteSource = null
        val parts = createExtractorCodec(uri, targetMs)
        extractor = parts.extractor
        codec = parts.codec
        // If the extractor seek landed before the target (or failed and the
        // stream starts at 0), decoded PCM before the target is discarded
        // in the decode loop instead of being written to the ring.
        discardUntilUs = if (targetMs > 0) targetMs * 1000 else -1L
    }

    private fun startDecodeThread() {
        stopDecode = false
        val ex = extractor ?: return
        val dec = codec ?: return
        val myGeneration = decodeGeneration.incrementAndGet()
        decodeFailed = false
        decodeThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            lastDecodeWriteMs = SystemClock.elapsedRealtime()
            try {
                val info = MediaCodec.BufferInfo()
                var inputEos = false
                var outputChecked = false
                while (!stopDecode && decodeGeneration.get() == myGeneration) {
                    if (!inputEos) {
                        val inIndex = dec.dequeueInputBuffer(10_000)
                        if (decodeGeneration.get() != myGeneration) break
                        when {
                            inIndex >= 0 -> {
                                val buf = dec.getInputBuffer(inIndex)!!
                                val n = ex.readSampleData(buf, 0)
                                if (n < 0) {
                                    Log.i(TAG, "Extractor input EOS at ${ex.sampleTime}us")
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
                    if (decodeGeneration.get() != myGeneration) break
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = dec.outputFormat
                            val r = runCatching { f.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(0)
                            val c = runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(0)
                            val encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            requirePcm16Output(r, c, encoding, sourceInfo)
                            outputChecked = true
                        }
                        outIndex >= 0 -> {
                            if (!outputChecked) {
                                val f = dec.outputFormat
                                val encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING))
                                    f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                                requirePcm16Output(f.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                                    f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), encoding, sourceInfo)
                                outputChecked = true
                            }
                            val discardUntil = discardUntilUs
                            if (discardUntil >= 0 && info.presentationTimeUs in 0 until discardUntil) {
                                // Fast-forwarding after a seek whose extractor
                                // seek landed short (or failed outright): drop
                                // decoded PCM until the target timestamp.
                                lastDecodeWriteMs = SystemClock.elapsedRealtime()
                                dec.releaseOutputBuffer(outIndex, false)
                            } else {
                                if (discardUntilUs >= 0) discardUntilUs = -1
                                val buf = dec.getOutputBuffer(outIndex)!!
                                if (info.size > 0) {
                                    require(info.size % (2 * sourceInfo.channels) == 0) { "Unaligned decoded PCM16 buffer" }
                                    buf.position(info.offset)
                                    buf.limit(info.offset + info.size)
                                    val written = NativeEngine.writePcm(buf.slice()) // JNI reads from address 0; slice at the valid-data offset
                                    // -2 means a seek/close superseded this thread; only -1 is a real failure.
                                    if (written == -1) {
                                        // A write aborted by an intentional seek/restart
                                        // (generation bump) must not poison the fresh
                                        // generation that replaced this thread.
                                        if (decodeGeneration.get() == myGeneration && !stopDecode) {
                                            Log.w(TAG, "Native PCM write rejected")
                                            decodeFailed = true
                                            NativeEngine.pcmFail()
                                            dec.releaseOutputBuffer(outIndex, false)
                                        }
                                        break
                                    } else if (written < 0) break
                                    lastDecodeWriteMs = SystemClock.elapsedRealtime()
                                }
                                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                dec.releaseOutputBuffer(outIndex, false)
                                if (eos) { Log.i(TAG, "Codec output EOS"); NativeEngine.pcmEof(); break }
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                // A superseded thread (seek/restart) must never fail the
                // fresh decode generation that replaced it.
                if (!stopDecode && decodeGeneration.get() == myGeneration) {
                    Log.w(TAG, "Decode thread died", e)
                    decodeFailed = true
                    runCatching { NativeEngine.pcmFail() }
                }
            }
        }, "SonoraPcmDecode").also { it.start() }
    }

    private fun startOutput() {
        val info = sourceInfo
        val fast = false
        val candidates = pcmOutputPlans(info, profile, backend, android.os.Build.VERSION.SDK_INT,
            settings.locked, settings.mixerFree, UsbAudioRuntime.manager?.devices?.value.orEmpty())
        // Raw USB is shared with FLAC. Strict policy applies to decoded PCM too.
        plan = negotiateOutput(candidates, generation, !settings.mixerFree, settings.mixerFree, { t ->
            trace = t
            signal.value = signal.value.copy(negotiation = t, fallbackReason = t.fallbackReason)
        }, info.sampleRate) { candidate, shared, record ->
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
        signal.value = signal.value.copy(fallbackReason = platformUsbFallbackReason(info, requireNotNull(plan),
            UsbAudioRuntime.manager?.devices?.value.orEmpty()) ?: signal.value.fallbackReason)
    }

    private fun startDirect(candidate: StreamPlan, record: (MixerRequest) -> Unit) {
        val active = token
        direct = createPcmOutput(candidate, audio, gain, settings.dither && !settings.locked) { reason ->
            scope.launch {
                runCatching {
                    synchronized(sync) {
                        if (token == active && opened) {
                            state.value = if (reason.contains("error")) EngineState.Error else EngineState.Stopped
                            refreshLocked()
                        }
                    }
                }.onFailure { Log.w(TAG, "Direct PCM completion handling failed", it) }
            }
        }
        direct!!.start(candidate, profile.deviceId, profile.framesPerBurst, record)
    }

    override fun play() = command {
        val startedAt = SystemClock.elapsedRealtime()
        synchronized(sync) {
            if (!opened || state.value == EngineState.Playing || state.value == EngineState.Draining) return@command
            try {
                if (plan == null) startOutput() else {
                    check(NativeEngine.nativeResume() == 0) { "Native resume failed" }
                    direct?.resumeFeeder()
                }
            } catch (e: Exception) {
                state.value = EngineState.Error
                signal.value = signal.value.copy(detail = e.message ?: "PCM bridge output failed")
                releaseLocked()
                return@command
            }
            refreshLocked()
        }
        Log.i(TAG, "play took ${SystemClock.elapsedRealtime() - startedAt}ms plan=${plan?.backend} state=${state.value}")
    }

    override fun pause() = command {
        synchronized(sync) {
            if (!opened) return@command
            var failure: Exception? = null
            try { direct?.pauseFeeder() } catch (e: Exception) { failure = e }
            try { NativeEngine.nativePause() } catch (e: Exception) { if (failure == null) failure = e }
            // A feeder timeout must not leave the UI believing audio paused:
            // surface it as an engine error so the coordinator retries via Media3.
            failure?.let {
                state.value = EngineState.Error
                signal.value = signal.value.copy(detail = it.message ?: "PCM bridge pause failed")
            }
            refreshLocked()
        }
    }

    override fun resume() = play()

    override suspend fun seekToMs(positionMs: Long): Result<Unit> {
        latestSeekMs = positionMs
        return withContext(Dispatchers.IO) {
            synchronized(sync) {
                val targetMs = positionMs.coerceAtLeast(0)
                // A newer seek arrived while this one waited for the lock:
                // doing the older one first would only delay the thumb.
                if (latestSeekMs != positionMs) return@synchronized Result.success(Unit)
                var wasPlaying = false
                var restarted = false
                try {
                    check(opened) { "No open source" }
                    val rate = sourceInfo.sampleRate
                    val targetFrame = targetMs * rate / 1000
                    wasPlaying = state.value == EngineState.Playing || state.value == EngineState.Draining
                    // Invalidate the running decode thread BEFORE the native seek
                    // bumps its producer generation, so its aborted in-flight
                    // write cannot pcmFail() the fresh generation.
                    stopDecode = true
                    decodeGeneration.incrementAndGet()
                    direct?.pauseFeeder()
                    val result = NativeEngine.pcmSeek(targetFrame)
                    check(result == 0) { "PCM seek failed ($result)" }
                    // Recreate extractor+decoder at the target instead of seeking
                    // the live extractor under its decode thread: the old thread
                    // is generation-invalidated and its blocked ranged read is
                    // interrupted by closing the data source (see restartDecodeAt).
                    restartDecodeAt(targetMs)
                    restarted = true
                    direct?.flushForSeek()
                    startDecodeThread()
                    if (wasPlaying) {
                        // Do not ungating on an empty ring: while Opus/WebM
                        // fast-forwards by timestamp the ring receives nothing.
                        // The poll loop resumes once the target is reached and
                        // the ring has data again (or on the deadline).
                        resumeAfterSeek = true
                        seekResumeDeadlineMs = SystemClock.elapsedRealtime() + 60_000
                    }
                    refreshLocked()
                    Result.success(Unit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Seek to ${positionMs}ms failed", e)
                    // A failed seek must not leave the decoder stopped and the
                    // feeder parked: restart the decode path and resume, so
                    // playback (and the next slider move) still works.
                    runCatching {
                        if (!restarted) restartDecodeAt(targetMs)
                        startDecodeThread()
                        if (wasPlaying) {
                            resumeAfterSeek = true
                            seekResumeDeadlineMs = SystemClock.elapsedRealtime() + 60_000
                        }
                        refreshLocked()
                    }.onFailure { Log.w(TAG, "Seek recovery failed", it) }
                    Result.failure(e)
                }
            }
        }
    }

    override suspend fun seekToFrame(frame: Long): Result<Unit> {
        val rate = sourceInfo.sampleRate
        return if (rate > 0) seekToMs(frame * 1000 / rate) else Result.failure(IllegalStateException("Missing source rate"))
    }

    override suspend fun pauseForRouteChange(): PlaybackProgress = withContext(Dispatchers.IO) {
        synchronized(sync) {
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
        commands.close()
        scope.cancel()
    }

    override fun refreshRoute() = command {
        synchronized(sync) {
            if (!opened) return@command
            val newProfile = HardwareAudioProfiler.inspect(audio)
            if (newProfile.deviceId == profile.deviceId) {
                profile = newProfile
                settings = DeviceAudioProfileStore(appContext).load(profile)
                refreshLocked()
                return@command
            }
            // Output device changed: reopen the stream at the current head.
            // Deliberately NO seek/reposition here: configureOutput keeps the
            // native ring and the decode thread keeps feeding it, so playback
            // continues from the buffered head. Seeking instead bumps the
            // native producer generation, aborting the in-flight decoded
            // write and poisoning the ring (the eternal-BUFFERING bug).
            val wasPlaying = state.value == EngineState.Playing || state.value == EngineState.Draining
            direct?.stop(); direct = null
            plan = null
            profile = newProfile
            settings = DeviceAudioProfileStore(appContext).load(profile)
            try {
                if (wasPlaying) startOutput()
            } catch (e: Exception) {
                decodeFailed = true
                state.value = EngineState.Error
                signal.value = signal.value.copy(detail = e.message ?: "PCM bridge route change failed")
                return@command
            }
            refreshLocked()
        }
    }

    private fun refreshLocked() {
        if (!opened && extractor == null) { state.value = EngineState.Idle; return }
        // Direct PCM has no AAudio stream: the native playback head only moves
        // when the AudioTrack head is handed to it. Without this the position
        // (and therefore the seek bar and synced lyrics) stays frozen.
        direct?.refreshDiagnostics()
        val snapshot = runCatching { NativeEngine.nativeSnapshot() }.getOrNull() ?: return
        if (snapshot.starvationCount > lastStarvation) {
            Log.w(TAG, "ring starved +${snapshot.starvationCount - lastStarvation} (total ${snapshot.starvationCount})")
            lastStarvation = snapshot.starvationCount
        }
        val xruns = snapshot.xrunCount
        if (xruns != null) {
            if (lastXruns >= 0 && xruns > lastXruns) Log.w(TAG, "xruns +${xruns - lastXruns} (total $xruns)")
            lastXruns = xruns
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastPollLogMs >= 3_000) {
            lastPollLogMs = nowElapsed
            Log.i(TAG, "poll state=${snapshot.state} pos=${snapshot.progress.positionMs}ms frame=${snapshot.progress.actualPlaybackFrame} submitted=${snapshot.progress.ringSubmittedFrames} ring=${snapshot.pipeline.bufferedSamples}/${snapshot.pipeline.capacitySamples} xruns=${snapshot.xrunCount} starv=${snapshot.starvationCount} rate=${snapshot.client.actualRate} backend=${snapshot.client.backend}")
        }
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
            detail = snapshot.detail + (direct?.let { "\n" + it.diagnosticsText } ?: ""),
            negotiation = trace, progress = snapshot.progress, pipeline = snapshot.pipeline,
            sourceScheme = sourceScheme,
        )
        // Native poll() converts a decode failure to Stopped (via close())
        // before the snapshot reads it, and StateFlow conflation can drop a
        // transient Error. Keep decode failures sticky-Error so the
        // coordinator's bridge retry actually fires instead of the session
        // sitting in BUFFERING forever.
        state.value = if (snapshot.state == EngineState.Stopped && decodeFailed) EngineState.Error else snapshot.state
        // A seek left the output gated while Opus/WebM fast-forwards by
        // timestamp. Resume only once the ring has audio again, so seeking
        // does not turn into thousands of underruns.
        if (resumeAfterSeek && opened && !decodeFailed) {
            val buffered = snapshot.pipeline.bufferedSamples
            val enough = discardUntilUs < 0 &&
                buffered >= (sourceInfo.sampleRate * sourceInfo.channels * 3 / 10).coerceAtLeast(1)
            if (enough || SystemClock.elapsedRealtime() >= seekResumeDeadlineMs) {
                resumeAfterSeek = false
                runCatching {
                    if (NativeEngine.nativeResume() == 0) direct?.resumeFeeder()
                }.onFailure { Log.w(TAG, "Resume after seek failed", it) }
            }
        }
    }

    private fun releaseLocked() {
        token++
        stopDecode = true
        decodeGeneration.incrementAndGet()
        resumeAfterSeek = false
        // Interrupt a decode thread blocked in a ranged read before joining.
        runCatching { remoteSource?.close() }
        direct?.stop()
        direct = null
        runCatching { NativeEngine.stop() }
        releaseDecodeResourcesLocked(joinTimeoutMs = 2_000)
        // Extractor release closes the range source, which also interrupts a
        // decode thread blocked in a ranged read.
        remoteSource = null
        plan = null
        opened = false
        eqSlot = null
        eqRevision = -1L
    }

    /**
     * Releases codec/extractor only after the decode thread is really gone.
     * A timed-out join means the thread may still be blocked in a ranged read;
     * releasing native objects under it would be a use-after-free. In that
     * case the codec/extractor are handed to a reaper that waits for the
     * thread to exit first.
     */
    private fun releaseDecodeResourcesLocked(joinTimeoutMs: Long) {
        val thread = decodeThread
        decodeThread = null
        if (thread != null) {
            thread.join(joinTimeoutMs)
            if (thread.isAlive) {
                val zombieCodec = codec
                val zombieExtractor = extractor
                val zombieFd = localFd
                codec = null
                extractor = null
                localFd = null
                Log.w(TAG, "Decode thread alive after ${joinTimeoutMs}ms; deferring codec/extractor release")
                Thread({
                    runCatching { thread.join() }
                    runCatching { zombieCodec?.stop() }
                    runCatching { zombieCodec?.release() }
                    runCatching { zombieExtractor?.release() }
                    runCatching { zombieFd?.close() }
                }, "SonoraPcmReaper").start()
                return
            }
        }
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { extractor?.release() }
        extractor = null
        runCatching { localFd?.close() }
        localFd = null
    }
}
