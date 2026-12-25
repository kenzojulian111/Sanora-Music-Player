package com.sonora.core.audio.dsd

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.sonora.core.audio.*
import com.sonora.core.audio.usb.UsbAudioRuntime
import com.sonora.core.audio.usb.UsbPcmAudioOutput
import com.sonora.core.audio.usb.selectUsbPlaybackTarget
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Pure exact-rate DSD-over-PCM (DoP) playback engine for .dsf and .dff files.
 *
 * Never resamples and never applies DSP/ReplayGain/dither so the 8-bit 0x05/0xFA
 * DoP markers and 16 DSD bits per 24-bit frame reach the DAC bit-exact. If the
 * active output does not accept the exact DoP carrier rate (e.g. 176.4 kHz for
 * DSD64), open() fails cleanly instead of falling back to a resampled stream.
 */
class DsdPlaybackEngine(
    context: Context,
    private val descriptorOpener: (suspend (Uri) -> ParcelFileDescriptor?)? = null,
) : SonoraPlaybackEngine, FrameSeekable {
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

    private var dsdInfo: DsdInfo? = null
    private var demuxer: DsdDemuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var input: FileInputStream? = null
    private var output: PcmOutput? = null
    private var feederJob: Job? = null
    private var opened = false
    private var closed = false
    @Volatile private var currentByte = 0L

    private fun release() {
        feederJob?.cancel()
        feederJob = null
        output?.stop()
        output = null
        if (opened) {
            runCatching { NativeEngine.stop() }
            opened = false
        }
        runCatching { input?.close() }
        input = null
        runCatching { pfd?.close() }
        pfd = null
        demuxer = null
        dsdInfo = null
    }

    private fun fail(error: Throwable) {
        release()
        state.value = EngineState.Error
        signal.value = signal.value.copy(detail = error.message ?: "DSD playback failed")
    }

    override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                check(!closed) { "Engine is closed" }
                // DoP requires raw USB. Refuse before opening the source or configuring native PCM.
                UsbAudioRuntime.requireLegacyPlaybackEnabled()
                check(NativeEngine.available) { "Native engine unavailable" }
                release()

                val fd = descriptorOpener?.invoke(uri)
                    ?: context.contentResolver.openFileDescriptor(uri, "r")
                    ?: error("Cannot open DSD source")
                pfd = fd
                val stream = FileInputStream(fd.fileDescriptor)
                input = stream
                val channel = stream.channel

                val headerBytes = ByteArray(4096)
                val headerBuf = ByteBuffer.wrap(headerBytes)
                channel.position(0)
                val read = channel.read(headerBuf)
                val info = DsdHeader.parse(headerBytes.copyOf(read.coerceAtLeast(0)))
                    ?: error("Unsupported or invalid DSD header")
                check(info.valid) { "Unsupported DSD format (${info.sampleRate} Hz, ${info.channels} ch)" }
                check(info.channels in 1..2) { "Native DoP path supports mono/stereo only" }

                val totalBytesPerChannel = info.dataLength / info.channels
                val totalDopFrames = totalBytesPerChannel / 2
                val carrierRate = info.dopCarrierRate

                // Pure exact-rate USB check: refuse instead of resampling.
                val usbManager = UsbAudioRuntime.manager
                val usbTarget = usbManager?.let {
                    selectUsbPlaybackTarget(it.devices.value, carrierRate, info.channels)
                } ?: error("No USB DAC supports exact DoP carrier rate $carrierRate Hz")

                check(NativeEngine.openPcm(carrierRate, info.channels, totalDopFrames)) {
                    NativeEngine.report()
                }
                opened = true
                dsdInfo = info
                currentByte = 0L
                demuxer = DsdDemuxer(info) { offset, length ->
                    val buf = ByteBuffer.allocate(length)
                    synchronized(channel) {
                        channel.position(offset)
                        val n = channel.read(buf)
                        if (n <= 0) ByteArray(0) else buf.array().copyOf(n)
                    }
                }

                // Force gain = 1.0 and dither = false so DoP markers stay bit-exact.
                val usbOut = UsbPcmAudioOutput(usbManager, usbTarget, gain = 1.0, dither = false)
                val plan = StreamPlan(
                    tier = 1,
                    backend = OutputBackend.DirectPcm,
                    rate = carrierRate,
                    encoding = android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED,
                    perfect = true,
                )
                usbOut.start(plan, usbTarget.device.deviceId, burst = 0) {}
                output = usbOut

                val source = SourceStreamInfo(
                    sampleRate = carrierRate,
                    bitsPerSample = 24,
                    channels = info.channels,
                    totalSamples = totalDopFrames,
                    mimeType = if (info.isDsf) "audio/x-dsf" else "audio/x-dff",
                )
                signal.value = AudioSignalPathDiagnostics(
                    source = source,
                    clientStream = usbOut.clientInfo(),
                    platformRoute = audio.routeInfo().copy(bitPerfect = true),
                    detail = "DoP ${info.sampleRate / 44_100}x via ${carrierRate} Hz 24-bit (no resampling, DSP bypassed)",
                )
                state.value = EngineState.Prepared
                source
            }.onFailure { if (it is CancellationException) throw it else fail(it) }
        }
    }

    private fun startFeeder() {
        feederJob?.cancel()
        val info = dsdInfo ?: return
        val reader = demuxer ?: return
        val packer = DopPacker(info.channels)
        val totalBytesPerChannel = info.dataLength / info.channels
        val framesPerChunk = 1024
        feederJob = scope.launch {
            try {
                while (isActive) {
                    val remainingBytes = totalBytesPerChannel - currentByte
                    val remainingFrames = (remainingBytes / 2).toInt()
                    if (remainingFrames <= 0) {
                        NativeEngine.pcmEof()
                        break
                    }
                    val count = minOf(framesPerChunk, remainingFrames)
                    val packed = reader.packDoP(currentByte, count, packer)
                    val direct = ByteBuffer.allocateDirect(packed.size).apply { put(packed); flip() }
                    val written = NativeEngine.writePcm24Packed(direct)
                    if (written < 0) break
                    currentByte += count * 2L
                    val playedFrames = NativeEngine.nativeGetActualPlaybackFrame()
                    val rate = info.dopCarrierRate.toLong()
                    position.value = PlaybackProgress(
                        actualPlaybackFrame = playedFrames,
                        ringSubmittedFrames = NativeEngine.nativeGetRingSubmittedFrames(),
                        totalFrames = totalBytesPerChannel / 2,
                        positionMs = if (rate > 0) playedFrames * 1000 / rate else 0,
                        durationMs = if (rate > 0) (totalBytesPerChannel / 2) * 1000 / rate else 0,
                        isSeekable = true,
                    )
                }
            } catch (_: CancellationException) {
                // Normal stop/seek cancellation.
            } catch (e: Throwable) {
                NativeEngine.pcmFail()
                fail(e)
            }
        }
    }

    override fun play() {
        scope.launch {
            lock.withLock {
                if (!opened || state.value == EngineState.Error) return@withLock
                NativeEngine.prefillPcm(150)
                if (NativeEngine.nativeResume() == 0) {
                    state.value = EngineState.Playing
                    startFeeder()
                }
            }
        }
    }

    override fun pause() {
        scope.launch {
            lock.withLock {
                if (!opened) return@withLock
                feederJob?.cancel()
                NativeEngine.nativePause()
                state.value = EngineState.Paused
            }
        }
    }

    override fun resume() = play()

    override suspend fun seekToFrame(frame: Long): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                val info = dsdInfo ?: error("No DSD stream open")
                val totalFrames = (info.dataLength / info.channels) / 2
                val clamped = frame.coerceIn(0L, totalFrames)
                val wasPlaying = state.value == EngineState.Playing
                feederJob?.cancel()
                currentByte = clamped * 2L
                check(NativeEngine.pcmSeek(clamped) == 0) { "DSD seek failed" }
                output?.flushForSeek()
                if (wasPlaying) startFeeder()
            }
        }
    }

    override suspend fun seekToMs(positionMs: Long): Result<Unit> {
        val info = dsdInfo ?: return Result.failure(IllegalStateException("No DSD stream open"))
        val frame = (positionMs.coerceAtLeast(0L) * info.dopCarrierRate) / 1000L
        return seekToFrame(frame)
    }

    override fun stop() {
        scope.launch {
            lock.withLock {
                release()
                state.value = EngineState.Stopped
            }
        }
    }

    override fun close() {
        closed = true
        scope.launch {
            lock.withLock {
                release()
                state.value = EngineState.Stopped
                scope.cancel()
            }
        }
    }

    override fun refreshRoute() = Unit

    override suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo> =
        Result.failure(UnsupportedOperationException("Gapless DSD requires sequential handoff"))
}
