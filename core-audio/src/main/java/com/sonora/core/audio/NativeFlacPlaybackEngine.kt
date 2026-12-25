package com.sonora.core.audio

import android.content.Context
import com.sonora.audio.HardwareAudioProfiler
import com.sonora.audio.HardwareDeviceClass
import com.sonora.audio.HardwareProfile
import com.sonora.audio.MixerMode
import com.sonora.core.audio.usb.DirectUsbSink
import com.sonora.core.audio.usb.DirectUsbRuntime
import com.sonora.core.audio.usb.UsbOutputBlocked
import kotlin.math.pow
import android.media.AudioManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Android fallback plans are cached independently of the Direct USB lease.
internal fun platformPlaybackPlans(negotiated: List<StreamPlan>, cached: StreamPlan?): List<StreamPlan> =
    if (cached == null) negotiated else listOf(cached) + negotiated.filter { it != cached }

/** One native owner per process. The hosting service owns all system playback policy. */
class NativeFlacPlaybackEngine(
    context: Context,
    private val forceShared: Boolean = false,
    private val forceDirect: Boolean = false,
    private val lowLatency: Boolean = false,
    private val descriptorOpener: (suspend (Uri) -> ParcelFileDescriptor?)? = null,
) : SonoraPlaybackEngine, FrameSeekable {
    private companion object {
        val ownership = Any()
        val generations = AtomicLong()
        var occupied = false
        // Last successfully opened plan per device+format+policy key. A
        // sequential handoff (e.g. next track with a different sample rate)
        // reopens output through here: trying the known-good plan first
        // avoids repeating every failed Exclusive/encoding attempt on each
        // track change. The cached plan is still opened — and verified —
        // normally, and negotiation falls through to the full list on failure.
        data class PlanKey(val deviceId: Int?, val rate: Int, val bits: Int, val channels: Int,
            val backend: OutputBackend, val locked: Boolean, val mixerFree: Boolean,
            val forceDirect: Boolean, val forceShared: Boolean, val api: Int)
        val planCache = mutableMapOf<PlanKey, StreamPlan>()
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
    private var usb: DirectUsbSink? = null
    private var backend = OutputBackend.Auto
    private var plan:StreamPlan?=null
    private lateinit var settings:DeviceSettings
    private var sourceScheme:String? = null
    private var gain=1.0
    private lateinit var profile:HardwareProfile
    private var route=PlatformRouteInfo()
    private var generation = 0L
    private val eqProfiles = EqProfiles(this.context)
    private var eqRevision = -1L
    private var eqSlot:Int? = null
    private var activeDeviceId: Int? = null
    private val transportRevision = AtomicLong()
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
                    if (opened) try { refresh() } catch (e: Throwable) { fail(e) }
                }
            }
        }
    }

    private fun release(failed: Boolean = false) {
        token++
        nextUri = null
        nextInfo = null
        // Join the only managed PCM consumer before the decoder or bound buffer can be reset.
        val previousUsb = usb
        usb = null
        previousUsb?.close(if (failed) "engine-error" else "engine-release")
        direct?.stop()
        direct = null
        if (ownsNative) {
            runCatching { NativeEngine.stop() }
            synchronized(ownership) { occupied = false }
            ownsNative = false
        }
        opened = false
        val trace = signal.value.negotiation
        if (trace != null) {
            val phase = if (failed || trace.phase == RoutePhase.FAILED) RoutePhase.FAILED else RoutePhase.CLOSED
            signal.value = signal.value.copy(
                clientStream = signal.value.clientStream.copy(streamState = "Closed"),
                platformRoute = signal.value.platformRoute.copy(bitPerfect = false),
                negotiation = trace.copy(phase = phase),
            )
        }
    }

    private fun fail(error: Throwable) {
        val blocked = error is UsbOutputBlocked || DirectUsbRuntime.requiresDirect
        val message = error.message ?: "Native control failed"
        if (error is UsbOutputBlocked && usb != null && ownsNative) {
            // A final completion can cross a gapless boundary after the last poll.
            // Keep source, generation and presented head together before release clears them.
            val snapshot = NativeEngine.nativeSnapshot()
            publishHead(snapshot)
            signal.value = signal.value.copy(source = snapshot.source)
        }
        release(failed = true)
        if (blocked && (error as? UsbOutputBlocked)?.reported != true) DirectUsbRuntime.blocked(message)
        // Publish the refusal before the coordinator observes Error and considers a retry.
        signal.value = signal.value.copy(detail = message, usbOutputBlocked = blocked)
        state.value = EngineState.Error
    }

    private suspend fun descriptor(uri: Uri, timeoutMs: Long = 5_000) = descriptorOpener?.invoke(uri) ?: boundedProviderRead(timeoutMs) {
        context.contentResolver.openFileDescriptor(uri, "r") ?: error("Cannot open source")
    }

    private suspend fun metadata(uri: Uri, timeoutMs: Long = 5_000) = descriptorOpener?.invoke(uri)?.let { fd ->
        ParcelFileDescriptor.AutoCloseInputStream(fd).use(FlacMetadataReader::read)
    } ?: boundedProviderRead(timeoutMs) {
        context.contentResolver.openInputStream(uri)?.use(FlacMetadataReader::read) ?: error("Cannot read metadata")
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
                transportRevision.incrementAndGet()
                generation = generations.incrementAndGet()
                activeDeviceId = null
                eqSlot = null
                sourceScheme = uri.scheme
                descriptor(uri).use { fd ->
                    check(NativeEngine.openDirect(fd.fd)) { NativeEngine.report() }
                }
                plan=null
                route=audio.routeInfo()
                signal.value = AudioSignalPathDiagnostics(platformRoute = route,
                    negotiation = NegotiationTrace(generation, RoutePhase.ROUTE_DETECTED))
                profile=HardwareAudioProfiler.inspect(audio)
                val store = DeviceAudioProfileStore(context)
                settings = if (DirectUsbRuntime.requiresDirect) store.loadDirectUsb() else store.load(profile)
                gain=if(settings.locked || settings.mode==ReplayGainMode.Off) 1.0 else try {
                    settings.gain(metadata(uri).tags)
                } catch (e: CancellationException) { throw e } catch (_: Exception) { 1.0 }
                signal.value = signal.value.copy(negotiation = NegotiationTrace(generation, RoutePhase.CAPABILITIES_READ))
                opened = true
                refresh()
                check(state.value != EngineState.Error) { signal.value.detail }
                Result.success(requireNotNull(source))
            } catch (e: CancellationException) {
                release()
                throw e
            } catch (e: Throwable) {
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
                // Matching USB tracks share the existing ring, packet clock and gain.
                // A format change or track-specific gain needs a drained reopen.
                check(settings.locked || settings.mode==ReplayGainMode.Off) { "Reopen to update ReplayGain" }
                // Speculative local reads must yield quickly to pause/focus loss.
                // A missed preopen falls back to a sequential open at the boundary.
                val readBudgetMs = if (usb != null) 100L else 5_000L
                val metadata = metadata(uri, readBudgetMs).source
                check(metadata.sampleRate == source?.sampleRate && metadata.channels == source?.channels && metadata.bitsPerSample == source?.bitsPerSample) {
                    "Format change requires endpoint reconfiguration"
                }
                check(direct?.actualEncoding != 21 || (metadata.bitsPerSample ?: 32) <= 24) { "Next precision requires I32 endpoint" }
                descriptor(uri, readBudgetMs).use {
                    check(NativeEngine.nativeSetNextTrack(it.fd) == 0) { "Next track could not be committed before decoder EOF" }
                }
                nextUri = uri
                nextInfo = metadata
                metadata
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    private fun command(block: () -> Unit) {
        scope.launch {
            lock.withLock {
                if (!closed) try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) { fail(e) }
            }
        }
    }

    private fun startOutput(revision: Long, resumeUsbOnly: Boolean = false) {
        val info=requireNotNull(source)
        if (revision != transportRevision.get()) throw CancellationException("Output superseded")
        // U7 overrides the Android selection before any platform stream is opened.
        // startDirect remains exclusively the Direct PCM fallback, never the old USB feeder.
        usb = DirectUsbSink.start(context, info, gain, settings.bitPerfectMode) { revision == transportRevision.get() }
        if (usb != null) {
            eqRevision = -1L
            eqSlot = null
            signal.value = signal.value.copy(negotiation = NegotiationTrace(generation, RoutePhase.STREAM_OPENING),
                fallbackReason = null)
            return
        }
        // A seek can lose its USB target while holding the engine lock. Only the route
        // coordinator may reopen Android after the release and output checks complete.
        if (resumeUsbOnly) return
        DirectUsbRuntime.requirePlatformAllowed()
        val planKey = PlanKey(profile.deviceId, info.sampleRate, info.bitsPerSample ?: 32, info.channels,
            backend, settings.locked, settings.mixerFree, forceDirect, forceShared, android.os.Build.VERSION.SDK_INT)
        val negotiated = StreamNegotiator.plans(info,profile,backend,android.os.Build.VERSION.SDK_INT,settings.locked)
            .filter { !forceDirect || it.encoding == 22 }
        val candidates = platformPlaybackPlans(negotiated, planCache[planKey])
        if (candidates.firstOrNull() != negotiated.firstOrNull()) {
            Log.i("SonoraNative", "trying cached output plan first: ${candidates.firstOrNull()}")
        }
        val fast = lowLatency && profile.deviceClass == HardwareDeviceClass.STANDARD_INTERNAL
        plan = negotiateOutput(candidates, generation, forceShared, settings.mixerFree, { trace ->
            signal.value = signal.value.copy(negotiation = trace, fallbackReason = trace.fallbackReason)
        }, info.sampleRate) { candidate, shared, record ->
            if (revision != transportRevision.get()) throw CancellationException("Output superseded")
            DirectUsbRuntime.requirePlatformAllowed()
            Log.i("SonoraNative", "Opening backend=" + candidate.backend + " rate=" + candidate.rate + " encoding=" + candidate.encoding + " candidateDevice=" + profile.deviceId + " shared=" + shared)
            val oboe = candidate.backend == OutputBackend.AAudio
            checkNativeOpen(NativeEngine.configureOutput(candidate.encoding, candidate.rate, oboe, shared, fast, gain, settings.dither && !settings.locked), oboe && !shared)
            try {
                if (oboe) {
                    val snapshot = NativeEngine.nativeSnapshot()
                    if (snapshot.state == EngineState.Error || snapshot.client.actualRate == null) {
                        throw OutputRejected(OpenFailure.DEVICE_DISCONNECTED, snapshot.detail)
                    }
                    Log.i("SonoraNative", "Opened " + snapshot.client)
                    snapshot.client
                } else {
                    startDirect(candidate, record)
                    checkNotNull(direct).clientInfo().also { Log.i("SonoraNative", "Opened " + it) }
                }
            } catch(e:Exception) {
                token++
                direct?.stop();direct=null
                throw e
            }
        }
        requireNotNull(plan).let { chosen -> synchronized(planCache) { planCache[planKey] = chosen } }
        signal.value = signal.value.copy(negotiation = signal.value.negotiation?.copy(phase = RoutePhase.ACTIVE))
    }
    private fun startDirect(candidate:StreamPlan, record:(MixerRequest)->Unit) {
            val active = token
            val finished:(String)->Unit = { reason ->
                scope.launch {
                    lock.withLock {
                        if (token == active && opened) {
                            refresh()
                            val failed = state.value == EngineState.Error || reason.contains("error")
                            release(failed)
                            state.value = if (failed) EngineState.Error else EngineState.Stopped
                            signal.value = signal.value.copy(detail = signal.value.detail + "\n" + reason)
                        }
                    }
                }
            }
            // Direct PCM always stays on AudioTrack, including manual, cached and fallback plans.
            direct = DirectPcmAudioOutput(audio, finished)
            direct!!.start(candidate,profile.deviceId,profile.framesPerBurst,record)
    }
    override fun play() {
        val revision = transportRevision.incrementAndGet()
        command {
            if (revision != transportRevision.get() || !opened || state.value == EngineState.Playing || state.value == EngineState.Draining) return@command
            if (plan == null) startOutput(revision) else {
                DirectUsbRuntime.requirePlatformAllowed()
                check(NativeEngine.nativeResume() == 0) { "Native resume failed" }
                direct?.resumeFeeder()
            }
            refresh()
            if (revision != transportRevision.get()) pauseLocked()
        }
    }

    override fun pause() {
        val revision = transportRevision.incrementAndGet()
        command { if (revision == transportRevision.get()) pauseLocked() }
    }

    override suspend fun pauseForRouteChange() = withContext(Dispatchers.IO) {
        transportRevision.incrementAndGet()
        lock.withLock {
            pauseLocked()
            position.value
        }
    }

    private fun pauseLocked() {
        if (opened && state.value in listOf(EngineState.Playing, EngineState.Draining)) {
            val wasUsb = usb != null
            usb?.close("pause")
            usb = null
            direct?.pauseFeeder()
            check(NativeEngine.nativePause() == 0) { "Native pause failed" }
            if (wasUsb) {
                // The fade can cross a queued track boundary. Publish it before
                // discarding any unreaped lookahead after a drain timeout.
                if (nextUri != null) refresh()
                val restored = NativeEngine.usbRestorePause()
                check(restored >= 0) { "USB resume position unavailable" }
                if (restored == 1) {
                    nextUri = null
                    nextInfo = null
                }
                eqRevision = -1L
                eqSlot = null
                signal.value = signal.value.copy(clientStream = signal.value.clientStream.copy(streamState = "Paused"),
                    negotiation = signal.value.negotiation?.copy(phase = RoutePhase.CLOSED))
            }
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
    override suspend fun seekToFrame(frame: Long): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock { seekLocked(frame) }
    }
    private fun seekLocked(frame: Long): Result<Unit> = runCatching {
        check(!closed && opened) { "No open source" }
        check(NativeEngine.nativeCanSeek() == 0) { "Source cannot seek or has a committed next track" }
        val playing = state.value in listOf(EngineState.Playing, EngineState.Draining)
        val wasUsb = usb != null
        val revision = transportRevision.get()
        if (playing && !wasUsb) DirectUsbRuntime.requirePlatformAllowed()
        if (wasUsb) {
            usb?.close("seek")
            usb = null
            check(NativeEngine.nativePause() == 0)
            eqRevision = -1L
            eqSlot = null
        }
        direct?.let {
            it.pauseFeeder()
            if (playing) check(NativeEngine.nativePause() == 0)
            it.flushForSeek()
        }
        check(NativeEngine.nativeSeekToFrame(frame.coerceIn(0, source!!.totalSamples)) == 0) { "Native seek failed" }
        if (playing && wasUsb && revision == transportRevision.get()) startOutput(revision, resumeUsbOnly = true)
        if (playing && direct != null) {
            check(NativeEngine.nativeResume() == 0)
            direct?.resumeFeeder()
        }
        refresh()
    }.onFailure { if (it is UsbOutputBlocked) fail(it) else if (opened) refresh() }

    override fun stop() {
        transportRevision.incrementAndGet()
        command {
            if (opened) refresh()
            release()
            state.value = EngineState.Stopped
        }
    }
    override fun close() {
        transportRevision.incrementAndGet()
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

    private fun publishHead(snapshot: NativeSnapshot) {
        source = snapshot.source
        if (nextUri != null && snapshot.progress.seekGeneration > position.value.seekGeneration) {
            sourceScheme = nextUri?.scheme
            events.tryEmit(TrackTransitionEvent(nextUri!!, true, snapshot.progress.seekGeneration))
            nextUri = null
            nextInfo = null
        }
        position.value = snapshot.progress
    }

    private fun refresh() {
        val music = usb
        music?.poll()
        direct?.refreshDiagnostics()
        val snapshot = NativeEngine.nativeSnapshot()
        publishHead(snapshot)
        val client = music?.client ?: when (plan?.backend) {
            OutputBackend.AAudio -> snapshot.client
            OutputBackend.DirectPcm -> direct?.clientInfo() ?: ClientStreamInfo()
            else -> ClientStreamInfo()
        }
        if (client.routedDeviceId != activeDeviceId) {
            eqRevision = -1L
            activeDeviceId = client.routedDeviceId
            profile = HardwareAudioProfiler.inspect(audio, activeDeviceId)
            route = audio.routeInfo()
        }
        val revision = EqProfiles.revision.get()
        val rate = client.actualRate
        if (rate != null && revision != eqRevision) {
            val selected = profile.eqRoute?.takeUnless { settings.locked }?.let { eqProfiles.load(it) }?.takeIf { it.enabled }
            val packet = selected?.eq?.prepare(rate)?.packet() ?: doubleArrayOf(1.0,1.0)
            if ((selected == null && eqSlot == null) || NativeEngine.setEq(rate,packet)) {
                eqRevision = revision
                eqSlot = selected?.slot
            }
        }
        val route = route.copy(
            eqSlot=eqSlot,
            tier=plan?.tier,bitPerfect=music == null && direct?.perfect==true, candidateName=profile.displayName,
            settings=settings, gain=music?.let { gain * 10.0.pow(it.gainDb / 20.0) } ?: gain,
            profile=profile,
            reportedHardwareRate = snapshot.hardwareRate,
            reportedHardwareFormat = snapshot.hardwareFormat,
            reportedHardwareChannels = snapshot.hardwareChannels,
        )
        // Preserve the last observable output configuration when EOF closes Oboe during polling.
        val observableClient = if (client.actualRate == null && signal.value.clientStream.actualRate != null) {
            signal.value.clientStream.copy(wiredDirectProfile = false)
        } else client.copy(wiredDirectProfile = plan?.let { selected ->
            selected.backend == OutputBackend.DirectPcm && client.routedDeviceId == profile.deviceId &&
                profile.mediaPolicyMatch && profile.deviceClass in listOf(HardwareDeviceClass.WIRED_ANALOG, HardwareDeviceClass.HI_RES_WIRED_OR_DAP) &&
                MixerMode(selected.rate, selected.encoding, if (client.actualChannels == 1) 4 else 12) in profile.directModes
        } == true)
        signal.value = AudioSignalPathDiagnostics(
            source, observableClient, route,
            music?.xruns ?: direct?.underruns ?: snapshot.xrunCount, snapshot.starvationCount, snapshot.decodeErrorCount,
            signal.value.fallbackReason,
            snapshot.detail + (direct?.let { "\n" + it.diagnosticsText } ?: ""),
            signal.value.negotiation?.let { trace ->
                if (music == null) trace else trace.copy(phase = when (client.streamState) {
                    "Started" -> RoutePhase.ACTIVE
                    "Opening" -> RoutePhase.STREAM_OPENING
                    else -> RoutePhase.CLOSED
                })
            }, snapshot.progress, snapshot.pipeline, sourceScheme,
        )
        if (snapshot.state == EngineState.Error && music != null) {
            fail(UsbOutputBlocked(snapshot.detail.ifBlank { "Direct USB playback failed" }))
            return
        }
        // No future completion can advance the head once the terminal drain has
        // expired. End the item without crediting its discarded tail as audio.
        state.value = if (music?.expiredAtEof == true) EngineState.Stopped else snapshot.state
        if (state.value in listOf(EngineState.Stopped, EngineState.Error)) release(state.value == EngineState.Error)
    }
}
