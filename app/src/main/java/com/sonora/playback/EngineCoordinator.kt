package com.sonora.playback

import android.content.Context
import android.provider.OpenableColumns
import android.net.Uri
import android.util.Log
import com.sonora.core.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class ActiveEngineType { NATIVE_FLAC, MEDIA3_FALLBACK }

/** Process bus only; playback policy and engine construction belong to PlaybackService. */
object PlaybackRuntime {
    val diagnostics = MutableStateFlow(AudioSignalPathDiagnostics())
    val backend = MutableStateFlow(OutputBackend.Auto)
    val fallback = MutableStateFlow(false)
    internal val nativeLowLatency = MutableStateFlow(false)
    val gaplessPreopen = MutableStateFlow(true)
    val pauseOnNoisy = MutableStateFlow(true)
    private var serviceEngine=java.lang.ref.WeakReference<EngineCoordinator>(null)
    var coordinator:EngineCoordinator?
        get()=serviceEngine.get()
        set(value) {serviceEngine=java.lang.ref.WeakReference(value)}
    fun selectBackend(value: OutputBackend) { coordinator?.switchBackend(value) ?: run { backend.value = value } }
    fun selectFallback(value: Boolean) { coordinator?.selectFallback(value) ?: run { fallback.value = value } }
}

/** All engine ownership, routing and handoffs run under one mutex on the service main scope. */
class EngineCoordinator(
    private val context: Context, private val scope: CoroutineScope,
    private val createEngine: (Boolean) -> SonoraPlaybackEngine = { native ->
        if (native) NativeFlacPlaybackEngine(context, lowLatency = PlaybackRuntime.nativeLowLatency.value) else Media3FallbackEngine(context)
    },
    private val flacProbe: (suspend (Uri) -> Boolean)? = null,
) {
    private val mutex = Mutex()
    private var engine: SonoraPlaybackEngine? = null
    private var observers = emptyList<Job>()
    private var current: Uri? = null
    private var currentMime: String? = null
    private var forceFallback = PlaybackRuntime.fallback.value
    private var pendingNext: Uri? = null
    private var playbackRequested = false
    val transitions = MutableSharedFlow<TrackTransitionEvent>(extraBufferCapacity = 4)
    private val mutableState = MutableStateFlow(EngineState.Idle)
    val playbackState = mutableState.asStateFlow()
    val state = playbackState
    private val mutableProgress = MutableStateFlow(PlaybackProgress())
    val progress = mutableProgress.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    private val engineType = MutableStateFlow<ActiveEngineType?>(null)
    val activeEngineType = engineType.asStateFlow()
    val diagnostics = PlaybackRuntime.diagnostics.asStateFlow()
    val preferredNativeBackend = PlaybackRuntime.backend.asStateFlow()

    private suspend fun disposeLocked() = withContext(NonCancellable) {
        observers.forEach { it.cancel() }
        observers.forEach { it.join() }
        observers = emptyList()
        val old = engine
        engine = null
        // NonCancellable prevents an interrupted handoff from leaving either renderer alive.
        try {
            if (old is NativeFlacPlaybackEngine) withContext(Dispatchers.IO) { old.close() }
            else withContext(Dispatchers.Main.immediate) { old?.close() }
        } finally {
            engineType.value = null
        }
        Log.i("SonoraCoordinator", "previous engine fully closed")
    }

    private suspend fun isFlac(uri: Uri, trackMime: String? = null) = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        if (EngineRouting.prefersNative(trackMime, uri.lastPathSegment) { false }) return@withContext true
        val displayName = runCatching { resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } }.getOrNull()
        if (EngineRouting.prefersNative(null, displayName) { false }) return@withContext true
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

    suspend fun openTrack(uri: Uri, forceMedia3: Boolean = PlaybackRuntime.fallback.value, trackMime: String? = null): Result<SourceStreamInfo> = mutex.withLock {
        openLocked(uri, forceMedia3, trackMime)
    }

    private suspend fun openLocked(uri: Uri, forceMedia3: Boolean, trackMime: String? = currentMime): Result<SourceStreamInfo> {
        try {
            disposeLocked()
            mutableState.value = EngineState.Prepared
            mutableProgress.value = PlaybackProgress()
            mutableError.value = null
            PlaybackRuntime.diagnostics.value = AudioSignalPathDiagnostics()
            current = uri
            currentMime = trackMime
            pendingNext = null
            forceFallback = forceMedia3
            currentCoroutineContext().ensureActive()
            val native = !forceMedia3 && (flacProbe?.invoke(uri) ?: isFlac(uri, trackMime))
            // Construction is synchronous on the service looper; ownership is recorded before open suspends.
            val selected = createEngine(native)
            engine = selected
            engineType.value = if (native) ActiveEngineType.NATIVE_FLAC else ActiveEngineType.MEDIA3_FALLBACK
            if(selected is NativeFlacPlaybackEngine) withContext(Dispatchers.IO) {
                val audio=context.getSystemService(android.media.AudioManager::class.java)
                PlaybackRuntime.backend.value=DeviceAudioProfileStore(context).load(com.sonora.audio.HardwareAudioProfiler.inspect(audio)).backend
            }
            val result = selected.open(uri, preferredNativeBackend.value)
            publish(selected)
            if (result.isFailure) {
                disposeLocked()
                mutableError.value = result.exceptionOrNull()?.message ?: "Cannot open source"
                mutableState.value = EngineState.Error
                return result
            }
            observers = listOf(
                scope.launch { selected.transitions.collect {
                    mutex.withLock { if (engine === selected) {
                        current = it.uri; currentMime = "audio/flac"; pendingNext = null
                        Log.i("SonoraCoordinator", "track-transition uri=${it.uri} seamless=${it.seamless} generation=${it.generation}")
                        transitions.emit(it)
                    } }
                } },
                scope.launch { selected.playbackState.collect { if (engine === selected) {
                    if (it == EngineState.Error) mutableError.value = selected.diagnostics.value.detail.ifBlank { "Playback failed" }
                    mutableState.value = it
                } } },
                scope.launch { selected.progress.collect { if (engine === selected) mutableProgress.value = it } },
                scope.launch { selected.diagnostics.collect { if (engine === selected) PlaybackRuntime.diagnostics.value = it } },
            )
            Log.i("SonoraCoordinator", "open engine=${engineType.value} success=${result.isSuccess}; other renderer closed")
            return result
        } catch (e: CancellationException) {
            disposeLocked()
            throw e
        } catch (e: Exception) {
            disposeLocked()
            mutableError.value = e.message
            mutableState.value = EngineState.Error
            return Result.failure(e)
        }
    }

    private fun publish(selected: SonoraPlaybackEngine) {
        mutableState.value = selected.playbackState.value
        mutableProgress.value = selected.progress.value
        PlaybackRuntime.diagnostics.value = selected.diagnostics.value
    }
    suspend fun setNextTrack(uri: Uri?, trackMime: String? = null): Result<SourceStreamInfo> = mutex.withLock {
        val selected = engine ?: return@withLock Result.failure(IllegalStateException("No open track"))
        // A different engine always requires a full sequential handoff through openLocked.
        if (uri != null && ((!forceFallback && (flacProbe?.invoke(uri) ?: isFlac(uri, trackMime))) != (engineType.value == ActiveEngineType.NATIVE_FLAC))) {
            return@withLock Result.failure(IllegalArgumentException("Next track requires engine handoff"))
        }
        selected.setNextTrack(uri).onSuccess {
            pendingNext = uri
            Log.i("SonoraCoordinator", "next-track-preopened uri=$uri sourceRate=${it.sampleRate} channels=${it.channels}")
        }.onFailure { Log.i("SonoraCoordinator", "next-track-preopen-rejected uri=$uri reason=${it.message}") }
    }
    fun play() { playbackRequested = true; scope.launch { mutex.withLock {
        val selected=engine ?: return@withLock
        if(selected.playbackState.value in listOf(EngineState.Stopped,EngineState.Error)) {
            current?.let {openLocked(it,forceFallback)}
        }
        engine?.play()
    } } }
    fun pause() { playbackRequested = false; scope.launch { mutex.withLock { engine?.pause() } } }
    fun resume() = play()
    suspend fun seekToMs(ms: Long): Result<Unit> = mutex.withLock {
        seekLocked { it.seekToMs(ms) }
    }
    suspend fun seekToFrame(frame: Long, rate: Int): Result<Unit> = mutex.withLock {
        seekLocked { (it as? NativeFlacPlaybackEngine)?.seekToFrame(frame) ?: it.seekToMs(if (rate > 0) frame * 1000 / rate else 0) }
    }
    private suspend fun seekLocked(seek: suspend (SonoraPlaybackEngine) -> Result<Unit>): Result<Unit> {
        val playing = state.value in listOf(EngineState.Playing, EngineState.Draining)
        if (pendingNext != null) {
            val uri = current ?: return Result.failure(IllegalStateException("No open track"))
            val result = openLocked(uri, forceFallback)
            if (result.isFailure) return Result.failure(result.exceptionOrNull()!!)
        }
        val selected = engine ?: return Result.failure(IllegalStateException("No open track"))
        val result = seek(selected)
        if (playing && selected.playbackState.value == EngineState.Prepared) selected.play()
        publish(selected)
        return result.onFailure { mutableError.value = it.message }
    }
    fun stop() { playbackRequested = false; scope.launch { mutex.withLock { engine?.stop() } } }
    fun refreshRoute() { scope.launch { mutex.withLock { engine?.refreshRoute() } } }
    private var routeChange: Job? = null
    fun routeChanged() {
        routeChange?.cancel()
        routeChange=scope.launch {
            delay(150)
            mutex.withLock {
                routeChange=null
                if (engineType.value == ActiveEngineType.NATIVE_FLAC) reopenLocked() else engine?.refreshRoute()
            }
        }
    }
    fun switchBackend(value: OutputBackend) { scope.launch { mutex.withLock {
        if (value != preferredNativeBackend.value) {
            if(flacProbe==null) withContext(Dispatchers.IO) {
                val store=DeviceAudioProfileStore(context)
                val profile=com.sonora.audio.HardwareAudioProfiler.inspect(context.getSystemService(android.media.AudioManager::class.java))
                store.save(store.load(profile).copy(backend=value))
            }
            PlaybackRuntime.backend.value = value
            if (engineType.value == ActiveEngineType.NATIVE_FLAC) reopenLocked()
        }
    } } }
    fun selectFallback(value: Boolean) { scope.launch { mutex.withLock {
        PlaybackRuntime.fallback.value = value
        if (forceFallback != value) { forceFallback = value; reopenLocked() }
    } } }
    internal fun selectLowLatency(value: Boolean) { scope.launch { mutex.withLock {
        if (PlaybackRuntime.nativeLowLatency.value != value) {
            PlaybackRuntime.nativeLowLatency.value = value
            if (engineType.value == ActiveEngineType.NATIVE_FLAC) reopenLocked()
        }
    } } }
    private suspend fun reopenLocked() {
        val uri = current ?: return
        val previous = engine
        val head = previous?.progress?.value ?: progress.value
        val sampleRate = previous?.diagnostics?.value?.source?.sampleRate
        val playing = playbackRequested
        val result = openLocked(uri, forceFallback)
        if (result.isSuccess) {
            val selected=engine ?: return
            if (selected.playbackState.value == EngineState.Error || selected.playbackState.value == EngineState.Stopped) return
            if (selected is NativeFlacPlaybackEngine && sampleRate == result.getOrNull()?.sampleRate) selected.seekToFrame(head.actualPlaybackFrame)
            else selected.seekToMs(head.positionMs)
            if (playing) selected.play()
        }
    }
    suspend fun release() = mutex.withLock {
        routeChange?.cancel()
        playbackRequested = false
        disposeLocked()
        current = null
        pendingNext = null
        mutableState.value = EngineState.Idle
    }
}
