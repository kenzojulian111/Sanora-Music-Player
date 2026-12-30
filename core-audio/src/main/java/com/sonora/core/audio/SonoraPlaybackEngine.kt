package com.sonora.core.audio

import android.net.Uri
import com.sonora.audio.HardwareProfile
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

enum class OutputBackend { Auto, AAudio, DirectPcm }
/** Ordinals match DecoderCore::State across JNI. */
enum class EngineState { Idle, Prepared, Playing, Paused, Draining, Stopped, Error }

/** Encoded source metadata. Native FLAC values come exclusively from STREAMINFO. */
data class SourceStreamInfo(
    val sampleRate: Int = 0,
    val bitsPerSample: Int? = null,
    val channels: Int = 0,
    val totalSamples: Long = 0,
    val mimeType: String? = null,
) {
    val durationMs: Long get() = if (sampleRate > 0) totalSamples * 1000 / sampleRate else 0
}

/** Client configuration, independent of source precision and platform/HAL capabilities. */
data class ClientStreamInfo(
    val backend: String = "",
    val requestedRate: Int? = null,
    val actualRate: Int? = null,
    val requestedEncoding: String? = null,
    val actualEncoding: String? = null,
    val channels: Int? = null,
    val sharingMode: String? = null,
    val sessionId: Int? = null,
    val routedDeviceId: Int? = null,
    val requestedChannels: Int? = null,
    val actualChannels: Int? = channels,
    val requestedSharingMode: String? = null,
    val requestedPerformanceMode: String? = null,
    val actualPerformanceMode: String? = null,
    val streamState: String? = null,
    val wiredDirectProfile: Boolean = false,
    /** Endpoint observed through the open output, independent of Android policy candidates. */
    val outputDeviceName: String? = null,
    /** UsbManager device ID; deliberately distinct from AudioDeviceInfo IDs. */
    val usbDeviceId: Int? = null,
    /** Valid PCM bits, which can be narrower than the output sample container. */
    val actualValidBits: Int? = null,
)

data class RouteDevice(
    val id: Int, val type: Int, val name: String,
    val sampleRates: List<Int>, val encodings: List<Int>, val channels: List<Int>,
    val isSink: Boolean = true, val isSource: Boolean = false,
)

/** Devices lists available outputs; routedDeviceId in ClientStreamInfo identifies the active one.
 * Empty capability lists and null hardware fields mean unspecified, never source-matching.
 */
data class PlatformRouteInfo(
    val devices: List<RouteDevice> = emptyList(),
    val primaryRateHint: Int? = null,
    val reportedHardwareRate: Int? = null,
    val reportedHardwareFormat: String? = null,
    val physicalEndpointVerified: Boolean = false,
    val reportedHardwareChannels: Int? = null,
    val tier:Int?=null, val bitPerfect:Boolean=false, val candidateName:String?=null, val settings:DeviceSettings?=null, val gain:Double=1.0,
    val profile: HardwareProfile? = null,
    val eqSlot:Int? = null,
)

/** Native counters use source frames per channel. Submitted includes buffered, unplayed PCM.
 * positionMs comes from the platform playback head, never the ring submission counter.
 * Media3 has no ring counter (zero); its frame count is estimated from its position and source rate.
 */
data class PlaybackProgress(
    val actualPlaybackFrame: Long = 0,
    val ringSubmittedFrames: Long = 0,
    val totalFrames: Long = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val seekGeneration: Long = 0,
    val isSeekable: Boolean = false,
)

data class NativePipeline(
    val bufferedSamples:Int, val capacitySamples:Int, val taps:Int, val phases:Int,
    val dither:Boolean, val filters:Int, val preamp:Double, val beta:Double, val cutoffPercent:Int,
)

data class AudioSignalPathDiagnostics(
    val source: SourceStreamInfo? = null,
    val clientStream: ClientStreamInfo = ClientStreamInfo(),
    val platformRoute: PlatformRouteInfo = PlatformRouteInfo(),
    val xrunCount: Int? = null,
    val starvationCount: Int = 0,
    val decodeErrorCount: Int = 0,
    val fallbackReason: String? = null,
    val detail: String = "",
    val negotiation: NegotiationTrace? = null,
    val progress: PlaybackProgress? = null,
    val pipeline: NativePipeline? = null,
    val sourceScheme: String? = null,
)

data class TrackTransitionEvent(val uri: Uri, val seamless: Boolean, val generation: Long)

interface FrameSeekable {
    suspend fun seekToFrame(frame: Long): Result<Unit>
}

/** Owns decoding/output only. The hosting service owns focus, routes, session and notifications.
 * open prepares without playing. Controls are serialized; close waits for all output to release.
 * stop/close are idempotent. A closed instance cannot be reused. Failures surface in Result and flows.
 */
interface SonoraPlaybackEngine {
    val playbackState: StateFlow<EngineState>
    val progress: StateFlow<PlaybackProgress>
    val diagnostics: StateFlow<AudioSignalPathDiagnostics>
    val transitions: SharedFlow<TrackTransitionEvent>
    suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo>
    fun play()
    fun pause()
    suspend fun pauseForRouteChange(): PlaybackProgress {
        pause()
        return progress.value
    }
    fun resume()
    suspend fun seekToMs(positionMs: Long): Result<Unit>
    fun stop()
    fun close()
    fun refreshRoute()
    /** Existing optional queue extension. Incompatible formats return failure for sequential handoff. */
    suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo>
}
