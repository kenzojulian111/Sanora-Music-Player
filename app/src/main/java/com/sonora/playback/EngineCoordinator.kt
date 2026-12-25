package com.sonora.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.OpenableColumns
import android.net.Uri
import android.util.Log
import com.sonora.core.audio.*
import com.sonora.core.audio.usb.DIRECT_USB_BACKEND
import com.sonora.core.audio.usb.DirectUsbRuntime
import com.sonora.core.audio.usb.UsbAudioRouteManager
import com.sonora.core.audio.usb.UsbAudioRuntime
import com.sonora.data.openQobuzDescriptor
import com.sonora.ytm.YtmStreamResolver
import com.sonora.addon.AddonStreamResolver
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun usbMediaRouteConfirmed(attachment: Long?, playbackDevices: List<Long>,
    usbOutputs: List<Int>, mediaOutput: Int?): Boolean = attachment != null &&
    playbackDevices.singleOrNull() == attachment && mediaOutput != null && usbOutputs.singleOrNull() == mediaOutput

enum class ActiveEngineType { NATIVE_FLAC, MEDIA3_FALLBACK, PCM_BRIDGE }

/** Process bus only; playback policy and engine construction belong to PlaybackService. */
object PlaybackRuntime {
    // A recreated service can start preparing before its predecessor finishes closing on IO.
    internal val outputOwner = Mutex()
    val diagnostics = MutableStateFlow(AudioSignalPathDiagnostics())
    internal val backendController = OutputBackendController()
    val outputBackend = backendController.state
    internal val session = MutableStateFlow<SonoraSessionPlayer?>(null)
    val fallback = MutableStateFlow(false)
    internal val nativeLowLatency = MutableStateFlow(false)
    val gaplessPreopen = MutableStateFlow(true)
    val pauseOnNoisy = MutableStateFlow(true)
    val offlineShuffleMode = MutableStateFlow(com.sonora.player.OfflineShuffleMode.RANDOM)
    // Main looper only. The service keeps the receiver alive through Activity recreation
    // and a retiring service keeps its lease until its last native FD has closed.
    private var usbOwners = 0
    val usbRouteManager get() = UsbAudioRuntime.manager
    internal fun retainUsb(context: Context): UsbAudioRouteManager {
        val manager = usbRouteManager ?: UsbAudioRouteManager(context.applicationContext).also {
            it.start()
            UsbAudioRuntime.manager = it
            DirectUsbRuntime.bind(context, it)
        }
        usbOwners++
        return manager
    }
    internal fun releaseUsb() {
        if (--usbOwners != 0) return
        DirectUsbRuntime.unbind()
        usbRouteManager?.stop()
        UsbAudioRuntime.manager = null
    }
    internal val musicVideo = MutableStateFlow<YtmVideoEngine?>(null)
    private var serviceEngine=java.lang.ref.WeakReference<EngineCoordinator>(null)
    var coordinator:EngineCoordinator?
        get()=serviceEngine.get()
        set(value) {serviceEngine=java.lang.ref.WeakReference(value)}
    suspend fun selectBackend(context: Context, value: OutputBackend) {
        coordinator?.let { it.switchBackend(value); return }
        // Settings can open before MediaController has connected to the service.
        val request = backendController.begin(value) ?: return
        try {
            BackendPreferences(context).save(value, null)
            backendController.finish(request)
        } catch (e: Exception) {
            backendController.finish(request, "Could not save output preference.")
            if (e is CancellationException) throw e
        }
    }
    fun selectFallback(value: Boolean) { coordinator?.selectFallback(value) ?: run { fallback.value = value } }
}

/** All engine ownership, routing and handoffs run under one mutex on the service main scope. */
class EngineCoordinator internal constructor(
    private val context: Context, private val scope: CoroutineScope,
    private val createEngine: (Boolean) -> SonoraPlaybackEngine = { native ->
        if (native) NativeFlacPlaybackEngine(
            context,
            lowLatency = PlaybackRuntime.nativeLowLatency.value,
            descriptorOpener = { uri -> openQobuzDescriptor(context, uri) },
        ) else Media3FallbackEngine(context)
    },
    private val flacProbe: (suspend (Uri) -> Boolean)? = null,
    private val createBridgeEngine: () -> SonoraPlaybackEngine = { MediaCodecPcmEngine(context) },
    private val backend: OutputBackendController = OutputBackendController(),
    private val preferences: BackendStore? = null,
    private val requiresDirect: () -> Boolean = { DirectUsbRuntime.requiresDirect },
    private val rejectAndroidOutput: () -> String = { DirectUsbRuntime.rejectAndroidOutput() },
) {
    private val mutex = Mutex()
    private var engine: SonoraPlaybackEngine? = null
    private var observers = emptyList<Job>()
    private var current: Uri? = null
    private var currentMime: String? = null
    private var musicVideo = false
    private var forceFallback = PlaybackRuntime.fallback.value
    private var nativeFallbackTried = false
    private var bridgeFallbackTried = false
    private var media3RetryTried = false
    private var pendingNext: Uri? = null
    private var queuedGeneration = 0L
    private val playbackRequested = MutableStateFlow(false)
    internal val wantsPlayback get() = playbackRequested.value
    private val usbReservationPending = MutableStateFlow(false)
    internal val usbPending = usbReservationPending.asStateFlow()
    internal val usbOutputPending get() = usbPending.value && !musicVideo
    private val transientLoss = MutableStateFlow(false)
    internal val focusSuppressed = transientLoss.asStateFlow()
    private val canPlay get() = playbackRequested.value && !transientLoss.value
    private val routeGeneration = MutableStateFlow(0L)
    private val generation get() = routeGeneration.value
    private var routeChange: Job? = null
    private var preparing: Job? = null
    private var outputs = emptyMap<Int, Int>()
    private data class Checkpoint(val uri: Uri, val head: PlaybackProgress, val sourceRate: Int?)
    private var checkpoint: Checkpoint? = null
    // During a user switch, retry the known-good backend at the captured head before normal fallback.
    private var testingOutput = false
    private data class PreparedOutput(val request: OutputBackendController.Request, val route: String?)
    private var unverifiedOutput: PreparedOutput? = null
    val transitions = MutableSharedFlow<TrackTransitionEvent>(extraBufferCapacity = 4)
    private val mutableState = MutableStateFlow(EngineState.Idle)
    val playbackState = mutableState.asStateFlow()
    internal val needsWake = combine(playbackRequested, playbackState, transientLoss, usbReservationPending) { requested, state, suppressed, waiting ->
        requested && !suppressed && (state == EngineState.Playing || state == EngineState.Draining ||
            state == EngineState.Prepared && (!waiting || musicVideo))
    }.distinctUntilChanged()
    val state = playbackState
    private val mutableProgress = MutableStateFlow(PlaybackProgress())
    val progress = mutableProgress.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    internal val hasUsbFailure: Boolean get() = engine?.let {
        it.playbackState.value == EngineState.Error && it.diagnostics.value.usbOutputBlocked
    } == true
    private val engineType = MutableStateFlow<ActiveEngineType?>(null)
    val activeEngineType = engineType.asStateFlow()
    val diagnostics = PlaybackRuntime.diagnostics.asStateFlow()
    val outputBackend = backend.state
    private val revision = MutableStateFlow(0L)
    internal val outputRevision = revision.asStateFlow()

    init {
        if (preferences != null) scope.launch {
            mutex.withLock {
                runCatching { preferences.read() }.onSuccess(backend::restore)
                    .onFailure { if (it is CancellationException) throw it }
            }
        }
    }

    private suspend fun disposeLocked() = withContext(NonCancellable) {
        observers.forEach { it.cancel() }
        observers.forEach { it.join() }
        observers = emptyList()
        val old = engine
        unverifiedOutput = null
        engine = null
        if (old is YtmVideoEngine) PlaybackRuntime.musicVideo.compareAndSet(old, null)
        // NonCancellable prevents an interrupted handoff from leaving either renderer alive.
        try {
            if (old is NativeFlacPlaybackEngine || old is MediaCodecPcmEngine) withContext(Dispatchers.IO) { old.close() }
            else withContext(Dispatchers.Main.immediate) { old?.close() }
        } finally {
            if (old != null) publishDiagnostics(old.diagnostics.value)
            engineType.value = null
            val ownership = PlaybackRuntime.outputOwner
            if (ownership.holdsLock(this@EngineCoordinator)) ownership.unlock(this@EngineCoordinator)
        }
        Log.i("SonoraCoordinator", "previous engine fully closed")
    }

    // Re-check the live policy after suspension. A failed USB attempt must also
    // stay failed if the DAC disappears just before the error collector runs.
    private fun canRetryViaAndroid(selected: SonoraPlaybackEngine) =
        !requiresDirect() && !selected.diagnostics.value.usbOutputBlocked

    private fun requireCompatibleOutput(native: Boolean) {
        check(native || musicVideo || !requiresDirect()) { rejectAndroidOutput() }
    }

    /** Keep YTM music video on Media3. Audio-only sources still obey the USB reservation. */
    private suspend fun closeAndroidForUsbLocked(): Boolean {
        if (musicVideo || engine == null || engineType.value == ActiveEngineType.NATIVE_FLAC || !requiresDirect()) return false
        playbackRequested.value = false
        checkpoint = null
        pendingNext = null
        disposeLocked()
        mutableError.value = rejectAndroidOutput()
        mutableState.value = EngineState.Error
        return true
    }

    private suspend fun isFlac(uri: Uri, trackMime: String? = null): Boolean {
        // Local mime/name checks are instant: keep them outside the bounded
        // provider read so a slow/hanging provider cannot time them out.
        if (EngineRouting.prefersNative(trackMime, uri.lastPathSegment) { false }) return true
        return boundedProviderRead {
            val resolver = context.contentResolver
            val displayName = runCatching { resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } }.getOrNull()
            if (EngineRouting.prefersNative(null, displayName) { false }) return@boundedProviderRead true
            EngineRouting.prefersNative(runCatching { resolver.getType(uri) }.getOrNull(), null) {
                runCatching {
                    resolver.openInputStream(uri)?.use { input ->
                        val header = ByteArray(4)
                        var count = 0
                        while (count < header.size) {
                            val read = input.read(header, count, header.size - count)
                            if (read <= 0) break
                            count += read
                        }
                        count == 4 && header.contentEquals(byteArrayOf(102, 76, 97, 67))
                    } == true
                }.getOrDefault(false)
            }
        }
    }

    /**
     * Local lossy probe (MP3/Opus/AAC/...): mime and display name only, no
     * header read. A false negative just falls back to Media3; a false
     * positive is corrected by the bridge itself, which fails open and the
     * coordinator retries through Media3.
     */
    private suspend fun isLossyLocal(uri: Uri, trackMime: String? = null): Boolean {
        // Local mime/name checks are instant: keep them outside the bounded
        // provider read so a slow/hanging provider cannot time them out.
        if (EngineRouting.isLossy(trackMime, uri.lastPathSegment)) return true
        return runCatching {
            boundedProviderRead {
                val resolver = context.contentResolver
                val displayName = runCatching { resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } }.getOrNull()
                if (EngineRouting.isLossy(null, displayName)) return@boundedProviderRead true
                EngineRouting.isLossy(runCatching { resolver.getType(uri) }.getOrNull(), displayName)
            }
        }.getOrDefault(false)
    }

    /** A failed YTM stream must not be handed to a retry from the mint cache. */
    private fun forgetYtmStream(uri: Uri) {
        if (uri.scheme == "ytm") uri.pathSegments.singleOrNull()?.let(YtmStreamResolver::forget)
    }

    private fun invalidateRoute(): Long {
        routeChange?.cancel()
        routeChange = null
        routeGeneration.value++
        return generation
    }

    suspend fun openTrack(uri: Uri, forceMedia3: Boolean = PlaybackRuntime.fallback.value, trackMime: String? = null,
                          isMusicVideo: Boolean = false): Result<SourceStreamInfo> {
        invalidateRoute()
        playbackRequested.value = false
        return mutex.withLock {
            checkpoint = null
            musicVideo = isMusicVideo && uri.scheme == "ytm"
            openLocked(uri, forceMedia3, trackMime)
        }
    }

    private suspend fun openLocked(uri: Uri, forceMedia3: Boolean, trackMime: String? = currentMime, restore: Checkpoint? = null, resetRetryFlags: Boolean = true): Result<SourceStreamInfo> {
        // Stop can interrupt a suspended provider or player open without cancelling the session's queue loop.
        return try {
            coroutineScope {
                preparing = coroutineContext.job
                prepareLocked(uri, forceMedia3, trackMime, restore, resetRetryFlags)
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            // Media3 uses a timeout for preparation. Its expiry must end buffering.
            if (e is TimeoutCancellationException && !testingOutput) {
                playbackRequested.value = false
                mutableError.value = "Source preparation timed out"
                mutableState.value = EngineState.Error
            }
            Result.failure(e)
        } finally {
            preparing = null
        }
    }

    private suspend fun prepareLocked(uri: Uri, forceMedia3: Boolean, trackMime: String?, restore: Checkpoint?, resetRetryFlags: Boolean = true): Result<SourceStreamInfo> {
        val startedAt = System.nanoTime()
        var phaseAt = startedAt
        fun mark(name: String) {
            val now = System.nanoTime()
            Log.i("SonoraCoordinator", "open-phase $name=${(now - phaseAt) / 1_000_000}ms total=${(now - startedAt) / 1_000_000}ms uri=$uri")
            phaseAt = now
        }
        try {
            disposeLocked()
            mark("dispose")
            // Retry/reopen of the SAME track must preserve the tried flags,
            // otherwise a track that fails at play time loops forever:
            // error -> retry sets flag -> reopen resets it -> error -> ...
            if (resetRetryFlags) {
                nativeFallbackTried = false
                bridgeFallbackTried = false
                media3RetryTried = false
            }
            mutableState.value = EngineState.Prepared
            mutableProgress.value = restore?.head ?: PlaybackProgress()
            mutableError.value = null
            current = uri
            currentMime = trackMime
            pendingNext = null
            forceFallback = forceMedia3
            currentCoroutineContext().ensureActive()
            // YouTube Music tracks arrive as ytm://watch/<videoId>: mint the
            // real stream URL (and the headers it must be fetched with) here,
            // once per open — so a seek/reopen always re-resolves instead of
            // replaying a URL past its expiry. Non-FLAC streams then decode
            // through the PCM bridge into the native output engine.
            var playbackUri = uri
            var videoAudio: YtmStreamResolver.Extracted? = null
            var streamHeaders: Map<String, String> = emptyMap()
            var streamMime: String? = null
            val isYtm = uri.scheme == "ytm"
            val isAddon = uri.scheme == "addon"
            val isDrive = uri.scheme == "drive"
            if (isYtm || isAddon || isDrive) requireCompatibleOutput(native = false)
            if (isYtm) {
                val videoId = uri.pathSegments.singleOrNull()?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Invalid YouTube Music track")
                // One deadline for the whole mint, so a struggling extractor
                // ends in a visible error instead of an endless BUFFERING
                // spinner. No blind second attempt: a second full pass could
                // double the wait and InnerTubeX already retries internally.
                val extracted = try {
                    withTimeout(YTM_EXTRACT_TIMEOUT_MS) { YtmStreamResolver.extract(context, videoId) }
                } catch (e: TimeoutCancellationException) {
                    throw IOException("YouTube Music stream timed out")
                } ?: throw IOException("YouTube Music stream unavailable")
                playbackUri = Uri.parse(extracted.url)
                if (musicVideo) videoAudio = extracted
                streamHeaders = extracted.headers
                streamMime = extracted.mimeType
            } else if (isAddon) {
                // Addon tracks (FLAC/AAC/MP4 from a user-configured addon
                // server) mint their stream URL per open, like YouTube Music.
                val configId = uri.authority?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Invalid addon track")
                val trackId = uri.pathSegments.singleOrNull()?.let { Uri.decode(it) }?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Invalid addon track")
                val extracted = AddonStreamResolver.extract(context, configId, trackId)
                    ?: run { delay(300); AddonStreamResolver.extract(context, configId, trackId) }
                    ?: throw IOException("Addon stream unavailable")
                playbackUri = Uri.parse(extracted.url)
                streamHeaders = extracted.headers
                streamMime = extracted.mimeType
            } else if (isDrive) {
                // Shared Google Drive file: resolve a URL that actually serves
                // the audio (Drive sometimes answers with a confirm page),
                // then stream it through Media3.
                val id = uri.authority?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Invalid Google Drive track")
                playbackUri = Uri.parse(DriveStream.resolve(id))
            }
            mark("extract")
            val native = !isYtm && !isAddon && !isDrive && (uri.scheme == "qobuz" ||
                ((!forceMedia3 || requiresDirect()) && (flacProbe?.invoke(uri) ?: isFlac(uri, trackMime))))
            requireCompatibleOutput(native)
            // Non-FLAC addons decode through MediaCodec into the native output
            // engine, so they are governed by the same source-rate-only
            // StreamNegotiator as local FLAC instead of bypassing it through
            // Media3. FLAC addons stay excluded: the bridge is PCM16. The
            // extractor is fed by a Media3-style ranged DataSource
            // (RangeHttpMediaDataSource), because MediaExtractor's built-in
            // HTTP source stalls on bounded-range streams.
            val bridgeMime = streamMime.orEmpty()
            // Lossy sources (local MP3/Opus/AAC and non-FLAC addons) decode
            // through the PCM bridge into the native ring instead of bypassing the
            // native engine through Media3. Lossless stays on the native
            // engine. YTM deliberately stays on Media3: ExoPlayer seeks
            // WebM/Opus with the container's cues, while the PCM bridge has
            // to decode from the start on every seek (a 3-minute jump took
            // ~50 s on device). Drive links likewise stay on Media3. The
            // extractor is fed by a Media3-style ranged DataSource
            // (RangeHttpMediaDataSource) for remote sources.
            val localLossy = !native && !isYtm && !isAddon && !isDrive &&
                runCatching { isLossyLocal(uri, trackMime) }.getOrDefault(false)
            val useBridge = EngineRouting.useBridge(
                forceMedia3 = forceMedia3,
                isYtm = isYtm,
                isDrive = isDrive,
                isAddon = isAddon,
                bridgeMime = bridgeMime,
                localLossy = localLossy,
            )
            // Construction is synchronous on the service looper; ownership is recorded before open suspends.
            PlaybackRuntime.outputOwner.lock(this)
            PlaybackRuntime.diagnostics.value = AudioSignalPathDiagnostics()
            requireCompatibleOutput(native)
            var selected: SonoraPlaybackEngine = when {
                videoAudio != null -> YtmVideoEngine(context, videoAudio)
                useBridge -> createBridgeEngine()
                else -> createEngine(native)
            }
            if (selected is Media3FallbackEngine) {
                selected.setStreamHeaders(streamHeaders)
                selected.setNextMimeType(streamMime)
            }
            if (selected is MediaCodecPcmEngine) {
                selected.setStreamHeaders(streamHeaders)
                selected.setNextMimeType(streamMime)
                // A refused googlevideo URL must not be reused from the mint
                // cache and its client must be excluded from the next attempt.
                selected.setStreamRefusedListener { url -> YtmStreamResolver.onRefused(url) }
            }
            engine = selected
            engineType.value = when {
                useBridge -> ActiveEngineType.PCM_BRIDGE
                native -> ActiveEngineType.NATIVE_FLAC
                else -> ActiveEngineType.MEDIA3_FALLBACK
            }
            if ((native || useBridge) && preferences != null && !outputBackend.value.isSwitching) {
                backend.restore(preferences.read())
            }
            // Auto retains the bridge's shared Oboe policy. Explicit PCM uses its AudioTrack path.
            val openBackend = if (useBridge && backend.selected == OutputBackend.Auto) OutputBackend.AAudio else backend.selected
            requireCompatibleOutput(native)
            var result = selected.open(playbackUri, openBackend)
            currentCoroutineContext().ensureActive()
            mark("engine-open")
            if (result.isFailure && useBridge && !testingOutput && canRetryViaAndroid(selected)) {
                // The bridge consumed/extractor-failed on a minted URL that
                // may now be spent: reopening through prepareLocked with
                // forceMedia3 re-mints a fresh stream instead of replaying
                // the same (possibly 404ing) playbackUri through Media3.
                Log.i("SonoraCoordinator", "PCM bridge open failed (${result.exceptionOrNull()?.message}); retrying through Media3 with a fresh stream")
                bridgeFallbackTried = true
                forgetYtmStream(uri)
                return openLocked(uri, forceMedia3 = true, trackMime = trackMime, restore = restore)
            }
            if (result.isFailure && selected is NativeFlacPlaybackEngine && !testingOutput && canRetryViaAndroid(selected)) {
                // Native FLAC ingress cannot open this source; fall back to
                // the proven Media3 path for the same (persistent) URI.
                Log.i("SonoraCoordinator", "selected engine open failed (${result.exceptionOrNull()?.message}); falling back to Media3")
                disposeLocked()
                requireCompatibleOutput(native = false)
                val fallbackEngine = createEngine(false)
                if (fallbackEngine is Media3FallbackEngine) {
                    fallbackEngine.setStreamHeaders(streamHeaders)
                    fallbackEngine.setNextMimeType(streamMime)
                }
                selected = fallbackEngine
                engine = selected
                engineType.value = ActiveEngineType.MEDIA3_FALLBACK
                result = selected.open(playbackUri, backend.selected)
                currentCoroutineContext().ensureActive()
            }
            if (result.isSuccess && restore != null) {
                val head = restore.head
                val info = result.getOrThrow()
                if (selected is FrameSeekable && restore.sourceRate == info.sampleRate && info.sampleRate > 0) {
                    if (head.actualPlaybackFrame > 0) selected.seekToFrame(head.actualPlaybackFrame).getOrThrow()
                } else if (head.positionMs > 0) selected.seekToMs(head.positionMs).getOrThrow()
                currentCoroutineContext().ensureActive()
            }
            if (result.isFailure && testingOutput) {
                disposeLocked()
                return result
            }
            requireCompatibleOutput(engineType.value == ActiveEngineType.NATIVE_FLAC)
            publish(selected)
            if (result.isFailure) {
                forgetYtmStream(uri)
                if (uri.scheme == "drive") uri.authority?.let(DriveStream::forget)
                disposeLocked()
                playbackRequested.value = false
                mutableError.value = result.exceptionOrNull()?.message ?: "Cannot open source"
                mutableState.value = EngineState.Error
                return result
            }
            if (selected is YtmVideoEngine) PlaybackRuntime.musicVideo.value = selected
            observers = listOf(
                scope.launch { selected.transitions.collect {
                    mutex.withLock { if (engine === selected) transitionLocked(it) }
                } },
                scope.launch { selected.playbackState.collect { if (engine === selected) {
                    if (it == EngineState.Error && testingOutput) return@collect
                    if (it == EngineState.Error) {
                        val wantedPlayback = playbackRequested.value
                        playbackRequested.value = false
                        current?.let(::forgetYtmStream)
                        mutableError.value = selected.diagnostics.value.detail.ifBlank { "Playback failed" }
                        Log.i("SonoraCoordinator", "engine error: ${mutableError.value}")
                        if (!canRetryViaAndroid(selected)) {
                            mutableState.value = EngineState.Error
                            return@collect
                        }
                        // Native output negotiation can fail at play time on
                        // devices/formats it cannot serve (no AAudio, no
                        // float/24-bit path, multichannel...). Retry this
                        // track once through Media3 instead of staying dead.
                        if (selected is NativeFlacPlaybackEngine && engineType.value == ActiveEngineType.NATIVE_FLAC && !nativeFallbackTried) {
                            nativeFallbackTried = true
                            val retryUri = current
                            if (retryUri != null) {
                                launchGuarded {
                                    mutex.withLock {
                                        if (engine === selected && current == retryUri && canRetryViaAndroid(selected)) {
                                            playbackRequested.value = wantedPlayback
                                            mutableError.value = null
                                            Log.i("SonoraCoordinator", "native playback failed; retrying through Media3")
                                            retryOpenLocked(retryUri)
                                        }
                                    }
                                }
                            }
                        } else if (selected is MediaCodecPcmEngine && engineType.value == ActiveEngineType.PCM_BRIDGE && !bridgeFallbackTried) {
                            // Bridge decode stall or output negotiation failure
                            // at play time: retry this track once through
                            // Media3 with a freshly minted stream, instead of
                            // staying dead (or reopening the bridge in a loop).
                            bridgeFallbackTried = true
                            val retryUri = current
                            if (retryUri != null) {
                                launchGuarded {
                                    mutex.withLock {
                                        if (engine === selected && current == retryUri && canRetryViaAndroid(selected)) {
                                            playbackRequested.value = wantedPlayback
                                            mutableError.value = null
                                            Log.i("SonoraCoordinator", "PCM bridge playback failed; retrying through Media3 with a fresh stream")
                                            retryOpenLocked(retryUri)
                                        }
                                    }
                                }
                            }
                        } else if (selected is Media3FallbackEngine && !media3RetryTried) {
                            // A Media3 decode/source error mid-track (rapid
                            // skip/seek spam can strand it) gets one fresh
                            // reopen of the same track instead of staying dead.
                            media3RetryTried = true
                            val retryUri = current
                            if (retryUri != null) {
                                launchGuarded {
                                    mutex.withLock {
                                        if (engine === selected && current == retryUri && canRetryViaAndroid(selected)) {
                                            playbackRequested.value = wantedPlayback
                                            mutableError.value = null
                                            Log.i("SonoraCoordinator", "Media3 playback failed; retrying track once")
                                            retryOpenLocked(retryUri)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    mutableState.value = it
                } } },
                scope.launch { selected.progress.collect { if (engine === selected) mutableProgress.value = it } },
                scope.launch { selected.diagnostics.collect { if (engine === selected) publishDiagnostics(it) } },
            )
            Log.i("SonoraCoordinator", "open engine=${engineType.value} success=${result.isSuccess}; other renderer closed")
            return result
        } catch (e: CancellationException) {
            disposeLocked()
            throw e
        } catch (e: Exception) {
            disposeLocked()
            if (testingOutput) return Result.failure(e)
            playbackRequested.value = false
            mutableError.value = e.message ?: "Cannot open or restore source"
            mutableState.value = EngineState.Error
            return Result.failure(e)
        }
    }

    private fun publish(selected: SonoraPlaybackEngine) {
        mutableState.value = selected.playbackState.value
        mutableProgress.value = selected.progress.value
        publishDiagnostics(selected.diagnostics.value)
    }

    private fun publishDiagnostics(value: AudioSignalPathDiagnostics) {
        if (PlaybackRuntime.coordinator?.let { it !== this } == true) return
        backend.report(if (engine == null) null else value.openBackend())
        PlaybackRuntime.diagnostics.value = if (engineType.value == ActiveEngineType.MEDIA3_FALLBACK) {
            value.copy(fallbackReason = when {
                engine is YtmVideoEngine -> "YouTube Music video · Standard Media3 audio · Not Direct USB UAC"
                forceFallback -> "Media3 selected manually"
                else -> "Media3 selected because the source was not identified as FLAC"
            })
        } else value
    }
    private suspend fun reconcilePresentedTrack(head: PlaybackProgress) {
        val next = pendingNext ?: return
        transitionLocked(TrackTransitionEvent(next, true, head.seekGeneration))
    }

    private suspend fun transitionLocked(event: TrackTransitionEvent) {
        if (pendingNext != event.uri || event.generation <= queuedGeneration) return
        current = event.uri
        currentMime = if (engineType.value == ActiveEngineType.NATIVE_FLAC) "audio/flac" else null
        pendingNext = null
        transitions.emit(event)
    }

    suspend fun setNextTrack(uri: Uri?, trackMime: String? = null): Result<SourceStreamInfo> = mutex.withLock {
        val selected = engine ?: return@withLock Result.failure(IllegalStateException("No open track"))
        // A ytm:// or addon:// uri cannot be pre-opened: its stream URL is
        // minted per open in prepareLocked. Failing here makes the session
        // player fall back to opening the next track on demand at the boundary.
        if (uri?.scheme == "ytm" || uri?.scheme == "addon") return@withLock Result.failure(IllegalArgumentException("Streamed tracks open on demand"))
        // A different engine always requires a full sequential handoff through openLocked.
        if (uri != null) {
            val usbPreopen = requiresDirect() || selected.diagnostics.value.openBackend() == DIRECT_USB_BACKEND
            // Do not wait for provider/network probes under the handover mutex while USB is playing.
            // Only attempt identified local FLAC. The decoder still validates its format.
            if (usbPreopen && (!(uri.scheme == "file" || uri.scheme == "content" && uri.authority == "media") ||
                    !EngineRouting.prefersNative(trackMime, uri.lastPathSegment) { false })) {
                return@withLock Result.failure(IllegalArgumentException("Open this source at the USB track boundary"))
            }
            val native = try {
                usbPreopen || uri.scheme == "qobuz" || (!forceFallback && (flacProbe?.invoke(uri) ?: isFlac(uri, trackMime)))
            } catch (e: java.io.IOException) {
                return@withLock Result.failure(e)
            }
            if (native != (engineType.value == ActiveEngineType.NATIVE_FLAC)) {
                return@withLock Result.failure(IllegalArgumentException("Next track requires engine handoff"))
            }
        }
        val beforeQueue = selected.progress.value.seekGeneration
        selected.setNextTrack(uri).onSuccess {
            queuedGeneration = beforeQueue
            pendingNext = uri
            Log.i("SonoraCoordinator", "next-track-preopened uri=$uri sourceRate=${it.sampleRate} channels=${it.channels}")
        }.onFailure { Log.i("SonoraCoordinator", "next-track-preopen-rejected uri=$uri reason=${it.message}") }
    }
    fun play() {
        playbackRequested.value = true
        startRequestedPlayback(restart = true)
    }

    private fun startRequestedPlayback(restart: Boolean) {
        // The handover restores the requested playback intent at the captured frame.
        if (DirectUsbRuntime.status.value.switching && !musicVideo) return
        val version = if (restart && hasUsbFailure) invalidateRoute() else generation
        launchGuarded { mutex.withLock {
            if (version != generation || !canPlay || routeChange?.isActive == true && engineType.value == ActiveEngineType.NATIVE_FLAC) return@withLock
            if (hasUsbFailure || state.value == EngineState.Stopped || state.value == EngineState.Error) {
                if (!restart) return@withLock
                val failedUsb = engine?.takeIf { hasUsbFailure }
                // The error can win the race with the normal transition collector.
                // Resolve the URI from the final presented generation before reopening.
                val head = failedUsb?.progress?.value
                if (head != null) reconcilePresentedTrack(head)
                val uri = current ?: return@withLock
                val restore = if (failedUsb != null && head != null)
                    Checkpoint(uri, head, failedUsb.diagnostics.value.source?.sampleRate) else null
                if (openLocked(uri, forceFallback, restore = restore).isFailure) return@withLock
            }
            if (version != generation || !canPlay || closeAndroidForUsbLocked()) return@withLock
            val prepared = unverifiedOutput
            if (prepared != null && backend.resumeVerification(prepared.request)) {
                // Playback may have been paused for a long time, or the user may have sought.
                val candidate = requireNotNull(engine)
                checkpoint = Checkpoint(requireNotNull(current), candidate.progress.value, candidate.diagnostics.value.source?.sampleRate)
                unverifiedOutput = null
                try {
                    switchOutputLocked(prepared.request, prepared.route, preparedAlready = true)
                } catch (e: Exception) {
                    backend.finish(prepared.request, "Output verification interrupted.")
                    throw e
                }
            } else engine?.play()
        } }
    }

    /**
     * Launches background playback work that must never take the process
     * down: failures are logged and surfaced instead of crashing an
     * unhandled coroutine exception.
     */
    private fun launchGuarded(block: suspend CoroutineScope.() -> Unit) {
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (t: Throwable) {
                Log.e("SonoraCoordinator", "Playback task failed", t)
                mutableError.value = t.message ?: "Playback task failed"
            }
        }
    }

    // A handoff can briefly have no renderer. The reservation still owns the focus policy.
    internal fun usesUsbFocusPolicy(): Boolean = !musicVideo && (requiresDirect() ||
        DirectUsbRuntime.status.value.busy || engine?.diagnostics?.value?.openBackend() == DIRECT_USB_BACKEND)

    internal fun setFocusSuppressed(suppressed: Boolean) {
        if (suppressed == transientLoss.value) return
        transientLoss.value = suppressed
        if (suppressed) pauseOutput() else if (playbackRequested.value) startRequestedPlayback(restart = false)
    }

    private fun pauseOutput() {
        launchGuarded { mutex.withLock {
            val selected = engine ?: return@withLock
            // Preserve EOF and error so the next play/seek can reopen the source.
            if (!canPlay && selected.playbackState.value != EngineState.Stopped &&
                selected.playbackState.value != EngineState.Error) selected.pause()
        } }
    }

    fun pause() {
        playbackRequested.value = false
        transientLoss.value = false
        pauseOutput()
    }
    fun resume() = play()
    suspend fun seekToMs(ms: Long) = seek { it.seekToMs(ms) }
    suspend fun seekToFrame(frame: Long, rate: Int) = seek {
        val sourceRate = it.diagnostics.value.source?.sampleRate
        when {
            it is FrameSeekable && (rate <= 0 || sourceRate == rate) -> it.seekToFrame(frame)
            rate > 0 -> it.seekToMs(frame * 1000 / rate)
            else -> Result.failure(IllegalArgumentException("Missing source rate for frame seek"))
        }
    }
    private suspend fun seek(move: suspend (SonoraPlaybackEngine) -> Result<Unit>): Result<Unit> {
        if (DirectUsbRuntime.status.value.switching && !musicVideo) {
            return Result.failure(IllegalStateException("USB handover in progress · retry seek"))
        }
        val reroute = routeChange?.isActive == true
        val version = invalidateRoute()
        return mutex.withLock {
            val uri = current ?: return@withLock Result.failure(IllegalStateException("No open track"))
            if (pendingNext != null || checkpoint != null || state.value == EngineState.Stopped ||
                reroute && engineType.value == ActiveEngineType.NATIVE_FLAC) {
                checkpoint = null
                val result = openLocked(uri, forceFallback)
                if (result.isFailure) return@withLock Result.failure(result.exceptionOrNull()!!)
            }
            val selected = engine ?: return@withLock Result.failure(IllegalStateException("No open track"))
            if (closeAndroidForUsbLocked()) return@withLock Result.failure(IllegalStateException(error.value))
            val result = move(selected)
            if (closeAndroidForUsbLocked()) return@withLock Result.failure(IllegalStateException(error.value))
            if (result.isSuccess && version == generation && canPlay && selected.playbackState.value == EngineState.Prepared) selected.play()
            publish(selected)
            if (result.isFailure) {
                mutableError.value = result.exceptionOrNull()?.message ?: "Seek failed"
                // A transient seek failure (slow stream reopen, decoder restart)
                // must not silently stop a playing track: only park playback
                // when the engine is actually dead. Otherwise resume, so the
                // slider's next move can still land.
                if (canPlay && selected.playbackState.value != EngineState.Error) {
                    runCatching { selected.play() }
                } else {
                    playbackRequested.value = false
                    runCatching { selected.pause() }
                }
            }
            result
        }
    }
    fun stop() {
        playbackRequested.value = false
        transientLoss.value = false
        invalidateRoute()
        cancelPendingOpen()
        launchGuarded { mutex.withLock {
            checkpoint = null
            pendingNext = null
            disposeLocked()
            mutableError.value = null
            mutableProgress.value = PlaybackProgress()
            mutableState.value = EngineState.Stopped
        } }
    }
    internal fun cancelPendingOpen() {
        preparing?.cancel()
    }
    /** Only eligibility transitions should reopen the FLAC stream, never meter or gain updates. */
    internal fun watchDirectUsb(
        targets: Flow<Long?>,
        isCurrent: (Long?) -> Boolean = { true },
        onInterrupted: () -> Unit = ::pause,
        resetButtons: () -> Unit = {},
        pauseOnDetach: () -> Boolean = { PlaybackRuntime.pauseOnNoisy.value },
        busy: () -> Boolean,
    ) = scope.launch {
        var first = true
        var previousTarget: Long? = null
        targets.distinctUntilChanged().collect { target ->
            if (!isCurrent(target)) return@collect
            val status = DirectUsbRuntime.status.value
            val switching = status.switching
            val strict = target != null && requiresDirect()
            val initial = first
            val previous = previousTarget
            first = false
            previousTarget = target
            usbReservationPending.value = strict && target < 0
            try {
                if (musicVideo || initial && !switching && (!strict || engine == null || busy())) return@collect
                if (!initial && !switching && previous == target) return@collect
                if (!switching && target == null && !busy() && checkpoint == null &&
                    engine?.diagnostics?.value?.openBackend().nativeBackend() != null) return@collect
                // Process detach and fallback in order. An unscoped broadcast can arrive after
                // the replacement session starts, or miss a permission loss without a detach.
                if (previous != null && previous != target) resetButtons()
                if (requiresUsbPause(previous, target, switching && !status.enabled, pauseOnDetach())) onInterrupted()
                val version = invalidateRoute()
                mutex.withLock {
                    if (version != generation || !isCurrent(target) || current == null || musicVideo) return@withLock
                    if (strict) {
                        if (!requiresDirect() || hasUsbFailure) return@withLock
                        if (engineType.value != ActiveEngineType.NATIVE_FLAC && engine != null) {
                            // Pause before a provider read. A local FLAC may have been playing
                            // through a forced Media3 route when the user enabled Direct USB.
                            captureCheckpointLocked()
                            val uri = current ?: return@withLock
                            val eligible = engineType.value == ActiveEngineType.MEDIA3_FALLBACK &&
                                uri.scheme !in setOf("ytm", "addon", "drive") &&
                                (uri.scheme == "qobuz" || (flacProbe?.invoke(uri) ?: isFlac(uri, currentMime)))
                            if (version != generation || !isCurrent(target) || !requiresDirect()) return@withLock
                            if (!eligible && closeAndroidForUsbLocked()) return@withLock
                        }
                        if (target < 0) {
                            // Keep the paused head until a grant or an explicit switch back.
                            captureCheckpointLocked()
                            return@withLock
                        }
                    }
                    if (engineType.value != ActiveEngineType.NATIVE_FLAC && checkpoint == null) return@withLock
                    captureCheckpointLocked()
                    if (version != generation || !isCurrent(target) || checkpoint == null) return@withLock
                    if (busy()) {
                        // A driver still owns the FD past the bounded drain. Do not start a second sink.
                        onInterrupted()
                        DirectUsbRuntime.handoverPaused()
                        return@withLock
                    }
                    if (switching && target == null && !DirectUsbRuntime.status.value.enabled && playbackRequested.value) {
                        // A USB endpoint being present does not guarantee Android selected it.
                        val restored = !DirectUsbRuntime.status.value.releaseFailed && awaitUsbMediaRoute()
                        if (version != generation || !isCurrent(target)) return@withLock
                        if (!restored) {
                            onInterrupted()
                            DirectUsbRuntime.handoverPaused()
                        }
                    }
                    if (version == generation) reopenLocked(version) { isCurrent(target) && !busy() }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.e("SonoraCoordinator", "USB handover failed", e)
                mutableError.value = e.message ?: "USB handover failed"
            } finally {
                if (switching && isCurrent(target)) DirectUsbRuntime.switchComplete()
            }
        }
    }

    private suspend fun awaitUsbMediaRoute(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val attachment = DirectUsbRuntime.status.value.attachmentId
        return withTimeoutOrNull(1200) {
            while (playbackRequested.value) {
                val media = withContext(Dispatchers.IO) {
                    runCatching { audio.getAudioDevicesForAttributes(attrs).singleOrNull()?.id }.getOrNull()
                }
                val devices = PlaybackRuntime.usbRouteManager?.devices?.value.orEmpty()
                    .filter { it.hasStreamingOut || it.playbackCapable }.map { it.attachmentId }
                if (usbMediaRouteConfirmed(attachment, devices, outputs.filterValues(::isUsbOutput).keys.toList(), media)) {
                    return@withTimeoutOrNull true
                }
                delay(60)
            }
            false
        } == true
    }

    private fun isUsbOutput(type: Int) = type == AudioDeviceInfo.TYPE_USB_DEVICE ||
        type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_USB_ACCESSORY

    internal fun outputsChanged(connected: Map<Int, Int>, suppressUsbChanges: Boolean = false) {
        val previous = outputs
        outputs = connected
        if (previous == connected || current == null) return
        // Android HAL output notifications do not own an active usbfs stream.
        // Driver restoration can also arrive after the suppression window and
        // would clear a USB failure before the user could explicitly retry.
        if (requiresDirect() && (hasUsbFailure || engine?.diagnostics?.value?.openBackend() == DIRECT_USB_BACKEND)) return
        // Claiming snd-usb-audio removes Android's USB endpoint. Restoring it adds a
        // new endpoint ID. Keep the latest map but let the USB receiver own detach.
        if (suppressUsbChanges) {
            if (previous.filterValues { !isUsbOutput(it) } == connected.filterValues { !isUsbOutput(it) }) return
        }
        val signal = diagnostics.value
        val active = signal.clientStream.routedDeviceId ?: signal.platformRoute.profile?.deviceId
        val added = connected.any { (id, type) -> previous[id] != type }
        if (!added && active != null && active in connected) {
            launchGuarded { mutex.withLock { engine?.refreshRoute() } }
        } else routeChanged()
    }

    fun routeChanged() {
        if (current == null || (hasUsbFailure && requiresDirect())) return
        val version = invalidateRoute()
        routeChange=scope.launch {
            try {
                delay(150)
                mutex.withLock {
                    if (generation != version || current == null || (hasUsbFailure && requiresDirect())) return@withLock
                    if (engineType.value == ActiveEngineType.NATIVE_FLAC || checkpoint != null) reopenLocked(version)
                    else engine?.refreshRoute()
                }
            } catch (e: CancellationException) { throw e }
            catch (t: Throwable) {
                Log.e("SonoraCoordinator", "Route change failed", t)
                mutableError.value = t.message ?: "Route change failed"
            }
        }
    }

    /** Re-applies the saved strict/bit-perfect policy to the current engine. */
    fun bitPerfectModeChanged() = routeChanged()

    fun switchBackend(value: OutputBackend) {
        val request = backend.begin(value) ?: return
        launchGuarded {
            try {
                mutex.withLock {
                    val route = preferences?.save(value, engine?.diagnostics?.value?.platformRoute?.settings?.key)
                    if (requiresDirect() || engine?.diagnostics?.value?.openBackend() == DIRECT_USB_BACKEND) {
                        // The Android backend preference applies when USB relinquishes this route.
                        backend.finish(request)
                    } else if (engineType.value == ActiveEngineType.NATIVE_FLAC || engineType.value == ActiveEngineType.PCM_BRIDGE) {
                        switchOutputLocked(request, route)
                    } else backend.finish(request) // No native stream to reopen (e.g. Media3 video).
                }
            } catch (e: Exception) {
                backend.finish(request, "Could not change output backend.")
                if (e is CancellationException) throw e
            }
        }
    }

    private suspend fun switchOutputLocked(request: OutputBackendController.Request, route: String?, preparedAlready: Boolean = false) {
        val version = invalidateRoute()
        captureCheckpointLocked()
        val restore = checkpoint
        if (restore == null) {
            val failed = state.value == EngineState.Error
            if (failed) preferences?.save(request.previous, route)
            backend.finish(request, if (failed) "Could not pause the previous output." else null)
            return
        }
        if (!preparedAlready) revision.value++
        testingOutput = true
        val success = try {
            val ready = preparedAlready || openLocked(restore.uri, forceFallback, restore = restore, resetRetryFlags = false).isSuccess
            val verified = ready && confirmOutput(request.target, version)
            if (!verified && version == generation) disposeLocked()
            verified
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (version == generation) disposeLocked()
            false
        } finally {
            testingOutput = false
        }
        if (success || version != generation) {
            if (success && !canPlay && backend.state.value.activeBackend == null) {
                unverifiedOutput = PreparedOutput(request, route)
            }
            if (version == generation) checkpoint = null
            backend.finish(request)
            return
        }
        backend.restoring(request)
        if (preparedAlready) revision.value++
        preferences?.save(request.previous, route)
        // Retain the first head: the rejected output might still be at frame zero.
        reopenLocked(version)
        backend.finish(request, "Requested output could not open. Check the active backend.")
    }
    /** open() only prepares a decoder. Its asynchronous play() negotiates the real output. */
    private suspend fun confirmOutput(target: OutputBackend, version: Long): Boolean {
        val candidate = engine ?: return false
        if (version != generation || !canPlay) return true
        if (closeAndroidForUsbLocked()) return false
        candidate.play()
        val result = withTimeoutOrNull(5_000) {
            combine(candidate.playbackState, candidate.diagnostics, playbackRequested, transientLoss, routeGeneration) { state, signal, requested, suppressed, currentVersion ->
                val actual = signal.openBackend()
                when {
                    version != currentVersion || !requested || suppressed -> true
                    state == EngineState.Error || state == EngineState.Stopped || signal.negotiation?.phase == RoutePhase.FAILED -> false
                    actual == null || (state != EngineState.Playing && state != EngineState.Draining) -> null
                    else -> actual == DIRECT_USB_BACKEND || target == OutputBackend.Auto || actual.nativeBackend() == target
                }
            }.filterNotNull().first()
        }
        publishDiagnostics(candidate.diagnostics.value)
        return result == true
    }

    fun selectFallback(value: Boolean) { launchGuarded { mutex.withLock {
        PlaybackRuntime.fallback.value = value
        if (forceFallback != value) { forceFallback = value; reopenLocked() }
    } } }
    internal fun selectLowLatency(value: Boolean) { launchGuarded { mutex.withLock {
        if (PlaybackRuntime.nativeLowLatency.value != value) {
            PlaybackRuntime.nativeLowLatency.value = value
            if (engineType.value == ActiveEngineType.NATIVE_FLAC) reopenLocked()
        }
    } } }
    /**
     * Reopens a track after a play-time engine failure and restores the wanted
     * transport state. Without the play() the replacement engine opened paused
     * and the user had to press play again.
     */
    private suspend fun retryOpenLocked(retryUri: Uri) {
        val reopened = openLocked(retryUri, forceMedia3 = true, trackMime = currentMime, resetRetryFlags = false)
        if (reopened.isSuccess && canPlay && !closeAndroidForUsbLocked()) engine?.play()
    }

    private suspend fun captureCheckpointLocked() {
        if (current == null) return
        if (checkpoint == null) {
            val previous = engine ?: return
            if (previous.playbackState.value == EngineState.Stopped) return
            if (previous.playbackState.value == EngineState.Error) playbackRequested.value = false
            val head = try {
                previous.pauseForRouteChange()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                disposeLocked()
                playbackRequested.value = false
                mutableError.value = e.message ?: "Failed to pause output"
                mutableState.value = EngineState.Error
                return
            }
            if (previous.playbackState.value == EngineState.Stopped) return
            if (previous.playbackState.value == EngineState.Error) playbackRequested.value = false
            reconcilePresentedTrack(head)
            checkpoint = Checkpoint(current ?: return, head, previous.diagnostics.value.source?.sampleRate)
        }
    }

    private suspend fun reopenLocked(version: Long = invalidateRoute(), routeCurrent: () -> Boolean = { true }) {
        captureCheckpointLocked()
        if (checkpoint == null) return
        // Keep the paused head across cancellation, even if the replacement has already opened at zero.
        val restore = requireNotNull(checkpoint)
        val result = openLocked(restore.uri, forceFallback, restore = restore, resetRetryFlags = false)
        checkpoint = null
        if (result.isSuccess && generation == version && canPlay && routeCurrent() && !closeAndroidForUsbLocked() &&
            state.value != EngineState.Error && state.value != EngineState.Stopped) engine?.play()
    }
    suspend fun release() {
        invalidateRoute()
        cancelPendingOpen()
        playbackRequested.value = false
        transientLoss.value = false
        mutex.withLock {
            disposeLocked()
            current = null
            checkpoint = null
            pendingNext = null
            mutableError.value = null
            mutableProgress.value = PlaybackProgress()
            mutableState.value = EngineState.Idle
        }
    }

    private companion object {
        /** Whole YTM URL mint, so a struggling extractor cannot buffer forever. */
        const val YTM_EXTRACT_TIMEOUT_MS = 25_000L
    }
}
