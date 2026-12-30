package com.sonora.playback

import android.content.Context
import android.provider.OpenableColumns
import android.net.Uri
import android.util.Log
import com.sonora.core.audio.*
import com.sonora.data.openQobuzDescriptor
import com.sonora.ytm.YtmStreamResolver
import com.sonora.addon.AddonStreamResolver
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    /** Attached USB audio-class devices with parsed UAC descriptors (permission-dependent). */
    val usbAudio = MutableStateFlow<List<com.sonora.core.audio.usb.UsbAudioDeviceInfo>>(emptyList())
    var usbRouteManager: com.sonora.core.audio.usb.UsbAudioRouteManager? = null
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
            descriptorOpener = { uri -> openDriveDescriptor(context, uri) ?: openQobuzDescriptor(context, uri) },
        ) else Media3FallbackEngine(context)
    },
    private val flacProbe: (suspend (Uri) -> Boolean)? = null,
    private val createBridgeEngine: () -> SonoraPlaybackEngine = { MediaCodecPcmEngine(context) },
    private val backend: OutputBackendController = OutputBackendController(),
    private val preferences: BackendStore? = null,
    private val resolveDrive: suspend (String) -> DriveStream.Resolved = DriveStream::resolveAudio,
) {
    private val mutex = Mutex()
    private var engine: SonoraPlaybackEngine? = null
    private var observers = emptyList<Job>()
    private var current: Uri? = null
    private var currentMime: String? = null
    private var musicVideo = false
    private var forceFallback = PlaybackRuntime.fallback.value
    private enum class Recovery { PCM, NATIVE_MEDIA3, BRIDGE_MEDIA3, MEDIA3 }
    private var recovery: Recovery? = null
    private var media3RetryTried = false
    private var pendingNext: Uri? = null
    private var queuedGeneration = 0L
    private val playbackRequested = MutableStateFlow(false)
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
    internal val needsWake = combine(playbackRequested, playbackState, transientLoss) { requested, state, suppressed ->
        requested && !suppressed && (state == EngineState.Playing || state == EngineState.Draining || state == EngineState.Prepared)
    }.distinctUntilChanged()
    val state = playbackState
    private val mutableProgress = MutableStateFlow(PlaybackProgress())
    val progress = mutableProgress.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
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

    private suspend fun isFlac(uri: Uri, trackMime: String? = null): Boolean {
        // Local mime/name checks are instant: keep them outside the bounded
        // provider read so a slow/hanging provider cannot time them out.
        if (EngineRouting.prefersNative(trackMime, uri.lastPathSegment) { false }) return true
        if (uri.scheme == "drive") {
            val id = uri.authority?.takeIf { it.isNotBlank() } ?: throw IOException("Invalid Google Drive track")
            return resolveDrive(id).isFlac
        }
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

    private suspend fun openLocked(uri: Uri, forceMedia3: Boolean, trackMime: String? = currentMime, restore: Checkpoint? = null, resetRetryFlags: Boolean = true, retry: Recovery? = null): Result<SourceStreamInfo> {
        // Stop can interrupt a suspended provider or player open without cancelling the session's queue loop.
        return try {
            coroutineScope {
                preparing = coroutineContext.job
                prepareLocked(uri, forceMedia3, trackMime, restore, resetRetryFlags, retry)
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

    private suspend fun prepareLocked(uri: Uri, forceMedia3: Boolean, trackMime: String?, restore: Checkpoint?, resetRetryFlags: Boolean, retry: Recovery?): Result<SourceStreamInfo> {
        val startedAt = System.nanoTime()
        var phaseAt = startedAt
        fun mark(name: String) {
            val now = System.nanoTime()
            Log.i("SonoraCoordinator", "open-phase $name=${(now - phaseAt) / 1_000_000}ms total=${(now - startedAt) / 1_000_000}ms")
            phaseAt = now
        }
        try {
            disposeLocked()
            mark("dispose")
            // Retry/reopen of the SAME track must preserve the tried flags,
            // otherwise a track that fails at play time loops forever:
            // error -> retry sets flag -> reopen resets it -> error -> ...
            if (resetRetryFlags) media3RetryTried = false
            recovery = retry
            val useMedia3 = forceMedia3 || retry != null && retry != Recovery.PCM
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
            var driveSource: DriveStream.Resolved? = null
            val isYtm = uri.scheme == "ytm"
            val isAddon = uri.scheme == "addon"
            val isDrive = uri.scheme == "drive"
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
                // then select libFLAC for FLAC or Media3 for other formats.
                val id = uri.authority?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Invalid Google Drive track")
                driveSource = resolveDrive(id)
            }
            mark("extract")
            val native = !isYtm && !isAddon && (uri.scheme == "qobuz" || (!useMedia3 &&
                (if (isDrive) EngineRouting.prefersNative(trackMime, uri.lastPathSegment) { driveSource?.isFlac == true }
                 else flacProbe?.invoke(uri) ?: isFlac(uri, trackMime))))
            // Native opens the original Drive identity through the ranged
            // descriptor provider; Media3 receives the resolved HTTP URL.
            if (isDrive) playbackUri = if (native) uri else Uri.parse(requireNotNull(driveSource).url)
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
            // ~50 s on device). Non-FLAC Drive links stay on Media3. The
            // extractor is fed by a Media3-style ranged DataSource
            // (RangeHttpMediaDataSource) for remote sources.
            val localLossy = !useMedia3 && !native && !isYtm && !isAddon && !isDrive &&
                runCatching { isLossyLocal(uri, trackMime) }.getOrDefault(false)
            val useBridge = EngineRouting.useBridge(
                forceMedia3 = useMedia3,
                isYtm = isYtm,
                isDrive = isDrive,
                isAddon = isAddon,
                bridgeMime = bridgeMime,
                localLossy = localLossy,
            )
            val policy = preferences?.policy()
            if (policy != null && !outputBackend.value.isSwitching) backend.restore(policy.backend)
            // FLAC and the PCM bridge both negotiate exclusive native output.
            // Keep the route settings visible so the user can turn strict mode off after failure.
            if (!native && !useBridge && policy?.mixerFree == true) {
                val reason = "No Android mixer requires native FLAC or a supported PCM bridge source. This source needs Android audio."
                publishDiagnostics(AudioSignalPathDiagnostics(platformRoute = policy.route, detail = reason))
                throw IOException(reason)
            }
            // Construction is synchronous on the service looper; ownership is recorded before open suspends.
            PlaybackRuntime.outputOwner.lock(this)
            PlaybackRuntime.diagnostics.value = AudioSignalPathDiagnostics()
            val selected: SonoraPlaybackEngine = when {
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
            val openBackend = when {
                !native && !useBridge -> backend.selected
                retry == Recovery.PCM && backend.selected == OutputBackend.Auto -> OutputBackend.DirectPcm
                else -> backend.selected
            }
            val result = selected.open(playbackUri, openBackend)
            currentCoroutineContext().ensureActive()
            mark("engine-open")
            val mixerFree = policy?.mixerFree == true || selected.diagnostics.value.platformRoute.settings?.mixerFree == true
            val allowMedia3 = !mixerFree && uri.scheme != "qobuz"
            if (result.isFailure && (native || useBridge) && !testingOutput && allowMedia3 &&
                result.exceptionOrNull() !is SecurityException && result.exceptionOrNull() !is CancellationException) {
                // open() only prepares the decoder. Re-enter the normal handoff to regain
                // ownership and re-mint remote URLs; don't mark this as a user selection.
                return openLocked(uri, forceMedia3, trackMime, restore, resetRetryFlags = false,
                    retry = if (native) Recovery.NATIVE_MEDIA3 else Recovery.BRIDGE_MEDIA3)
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
                        val signal = selected.diagnostics.value
                        val failedOutput = signal.negotiation?.phase == RoutePhase.FAILED
                        val retryUri = current
                        val next = when {
                            !playbackRequested.value || retryUri == null -> null
                            (native || useBridge) && failedOutput && retry != Recovery.PCM &&
                                openBackend in listOf(OutputBackend.Auto, OutputBackend.AAudio) &&
                                backend.selected == OutputBackend.Auto -> Recovery.PCM
                            !allowMedia3 || signal.platformRoute.settings?.mixerFree == true -> null
                            native && (failedOutput || selected is NativeFlacPlaybackEngine) -> Recovery.NATIVE_MEDIA3
                            useBridge && (failedOutput || selected is MediaCodecPcmEngine) -> Recovery.BRIDGE_MEDIA3
                            selected is Media3FallbackEngine && !media3RetryTried -> {
                                media3RetryTried = true
                                retry ?: Recovery.MEDIA3
                            }
                            else -> null
                        }
                        retryUri?.let(::forgetYtmStream)
                        if (next != null && retryUri != null) {
                            // Do not publish a terminal error before recovery: the session would
                            // pause and revoke the play request. Later pause/stop must still win.
                            val version = generation
                            mutableState.value = EngineState.Prepared
                            launchGuarded { mutex.withLock {
                                if (generation == version && engine === selected && current == retryUri) {
                                    val restoreHead = Checkpoint(retryUri, selected.progress.value, signal.source?.sampleRate)
                                    revision.value++
                                    val reopened = openLocked(retryUri, forceFallback, restore = restoreHead,
                                        resetRetryFlags = false, retry = next)
                                    if (reopened.isSuccess && version == generation && canPlay) engine?.play()
                                }
                            } }
                            return@collect
                        }
                        playbackRequested.value = false
                        mutableError.value = signal.detail.ifBlank { "Playback failed" }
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
                recovery == Recovery.NATIVE_MEDIA3 && current?.scheme == "drive" -> "Google Drive FLAC: Media3 compatibility playback after native FLAC failed"
                recovery == Recovery.NATIVE_MEDIA3 && currentMime == "audio/flac" -> "Media3 compatibility playback after native FLAC failed"
                recovery == Recovery.NATIVE_MEDIA3 -> "Media3 compatibility playback after native lossless decoder failed"
                recovery == Recovery.BRIDGE_MEDIA3 -> "Media3 compatibility playback after PCM bridge failed"
                forceFallback -> "Media3 compatibility playback requested"
                current?.scheme == "drive" -> "Google Drive: Media3 playback for this source"
                current?.scheme == "ytm" -> "YouTube Music: Standard Media3 audio; not Direct USB UAC"
                else -> "Media3 playback for a format outside the native FLAC and PCM16 bridge"
            })
        } else if (recovery == Recovery.PCM && value.fallbackReason == null) {
            value.copy(fallbackReason = "Automatic native output unavailable; retrying the PCM compatibility path")
        } else value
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
            val native = try {
                uri.scheme == "qobuz" || (!forceFallback && (flacProbe?.invoke(uri) ?: isFlac(uri, trackMime)))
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
            Log.i("SonoraCoordinator", "next-track-preopened sourceRate=${it.sampleRate} channels=${it.channels}")
        }.onFailure { Log.i("SonoraCoordinator", "next-track-preopen-rejected reason=${it::class.simpleName}") }
    }
    fun play() {
        playbackRequested.value = true
        startRequestedPlayback(restart = true)
    }

    private fun startRequestedPlayback(restart: Boolean) {
        val version = generation
        launchGuarded { mutex.withLock {
            if (version != generation || !canPlay || routeChange?.isActive == true && engineType.value == ActiveEngineType.NATIVE_FLAC) return@withLock
            if (state.value == EngineState.Stopped || state.value == EngineState.Error) {
                if (!restart) return@withLock
                current?.let { openLocked(it, forceFallback) }
            }
            if (version != generation || !canPlay) return@withLock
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
            val result = move(selected)
            if (result.isSuccess && version == generation && canPlay && selected.playbackState.value == EngineState.Prepared) selected.play()
            publish(selected)
            if (result.isFailure) {
                mutableError.value = result.exceptionOrNull()?.message ?: "Seek failed"
                // A transient seek failure (slow stream reopen, decoder restart)
                // must not silently stop a playing track: only park playback
                // when the engine is actually dead. Otherwise resume, so the
                // slider's next move can still land.
                if (playbackRequested.value && selected.playbackState.value != EngineState.Error) {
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
    internal fun outputsChanged(connected: Map<Int, Int>) {
        val previous = outputs
        outputs = connected
        if (previous == connected || current == null) return
        val signal = diagnostics.value
        val active = signal.clientStream.routedDeviceId ?: signal.platformRoute.profile?.deviceId
        val added = connected.any { (id, type) -> previous[id] != type }
        if (!added && active != null && active in connected) {
            launchGuarded { mutex.withLock { engine?.refreshRoute() } }
        } else routeChanged()
    }

    fun routeChanged() = updateRoute(settingsChanged = false)

    private fun updateRoute(settingsChanged: Boolean) {
        if (current == null) return
        val version = invalidateRoute()
        routeChange=scope.launch {
            try {
                if (!settingsChanged) delay(150)
                mutex.withLock {
                    if (generation != version || current == null) return@withLock
                    when {
                        engineType.value == ActiveEngineType.NATIVE_FLAC || checkpoint != null -> reopenLocked(version)
                        engine == null -> preferences?.policy()?.let { policy ->
                            publishDiagnostics(AudioSignalPathDiagnostics(platformRoute = policy.route))
                            val uri = current
                            if (uri != null && mutableState.value == EngineState.Error && !policy.mixerFree) {
                                openLocked(uri, forceFallback,
                                    restore = Checkpoint(uri, mutableProgress.value, null))
                            }
                        }
                        // The bridge and Media3 cannot silently keep a shared stream after a
                        // route or settings change that requires exclusive playback.
                        preferences?.policy()?.mixerFree == true -> reopenLocked(version)
                        else -> engine?.refreshRoute()
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (t: Throwable) {
                Log.e("SonoraCoordinator", "Route change failed", t)
                mutableError.value = t.message ?: "Route change failed"
            }
        }
    }

    /** Re-applies the saved strict/bit-perfect policy to the current engine. */
    fun bitPerfectModeChanged() = updateRoute(settingsChanged = true)

    fun switchBackend(value: OutputBackend) {
        val request = backend.begin(value) ?: return
        launchGuarded {
            try {
                mutex.withLock {
                    val route = preferences?.save(value, engine?.diagnostics?.value?.platformRoute?.settings?.key)
                    if (engineType.value == ActiveEngineType.NATIVE_FLAC || engineType.value == ActiveEngineType.PCM_BRIDGE) {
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
            var verified = ready && confirmOutput(request.target, version)
            if (!verified && ready && request.target == OutputBackend.Auto && version == generation && canPlay) {
                verified = openLocked(restore.uri, forceFallback, restore = restore,
                    resetRetryFlags = false, retry = Recovery.PCM).isSuccess &&
                    confirmOutput(OutputBackend.DirectPcm, version)
            }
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
        candidate.play()
        val result = withTimeoutOrNull(5_000) {
            combine(candidate.playbackState, candidate.diagnostics, playbackRequested, transientLoss, routeGeneration) { state, signal, requested, suppressed, currentVersion ->
                val actual = signal.openBackend()
                when {
                    version != currentVersion || !requested || suppressed -> true
                    state == EngineState.Error || state == EngineState.Stopped || signal.negotiation?.phase == RoutePhase.FAILED -> false
                    actual == null || (state != EngineState.Playing && state != EngineState.Draining) -> null
                    else -> target == OutputBackend.Auto || actual.nativeBackend() == target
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
            // Native refresh can cross a gapless boundary before its event acquires this mutex.
            pendingNext?.let { next ->
                if (head.seekGeneration > queuedGeneration) transitionLocked(TrackTransitionEvent(next, true, head.seekGeneration))
            }
            checkpoint = Checkpoint(current ?: return, head, previous.diagnostics.value.source?.sampleRate)
        }
    }

    private suspend fun reopenLocked(version: Long = invalidateRoute()) {
        captureCheckpointLocked()
        if (checkpoint == null) return
        // Keep the paused head across cancellation, even if the replacement has already opened at zero.
        val restore = requireNotNull(checkpoint)
        val result = openLocked(restore.uri, forceFallback, restore = restore, resetRetryFlags = false)
        checkpoint = null
        if (result.isSuccess && generation == version && canPlay &&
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
