package com.sonora.core.audio

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow

enum class OutputBackend { AAudio, DirectPcm }
enum class EngineState { Idle, Prepared, Playing, Paused, Draining, Stopped, Error }
data class SourceStreamInfo(val sampleRate: Int=0, val bitsPerSample: Int?=null, val channels: Int=0, val totalSamples: Long=0, val mimeType: String?=null) {
 val durationMs: Long get()=if(sampleRate>0) totalSamples*1000/sampleRate else 0
}
data class ClientStreamInfo(val backend: String="", val requestedRate: Int?=null, val actualRate: Int?=null, val requestedEncoding: String?=null, val actualEncoding: String?=null, val channels: Int?=null, val sharingMode: String?=null, val sessionId: Int?=null, val routedDeviceId: Int?=null)
data class RouteDevice(val id: Int, val type: Int, val name: String, val sampleRates: List<Int>, val encodings: List<Int>, val channels: List<Int>)
data class PlatformRouteInfo(val devices: List<RouteDevice> = emptyList(), val primaryRateHint: Int?=null, val reportedHardwareRate: Int?=null, val reportedHardwareFormat: String?=null, val physicalEndpointVerified: Boolean=false)
data class PlaybackProgress(val actualPlaybackFrame: Long=0,val ringSubmittedFrames: Long=0,val totalFrames: Long=0,val positionMs: Long=0,val durationMs: Long=0,val seekGeneration: Long=0)
data class AudioSignalPathDiagnostics(val source: SourceStreamInfo?=null,val clientStream: ClientStreamInfo=ClientStreamInfo(),val platformRoute: PlatformRouteInfo=PlatformRouteInfo(),val xrunCount: Int?=null,val starvationCount: Int=0,val decodeErrorCount: Int=0,val fallbackReason: String?=null,val detail: String="")
data class TrackTransitionEvent(val uri: Uri,val seamless: Boolean,val generation: Long)
interface SonoraPlaybackEngine {
 val transitions: kotlinx.coroutines.flow.SharedFlow<TrackTransitionEvent>
 suspend fun setNextTrack(uri: Uri?): Result<SourceStreamInfo>
 val playbackState: StateFlow<EngineState>
 val progress: StateFlow<PlaybackProgress>
 val diagnostics: StateFlow<AudioSignalPathDiagnostics>
 suspend fun open(uri: Uri,backend: OutputBackend): Result<SourceStreamInfo>
 fun play()
 fun pause()
 fun resume()
 suspend fun seekToMs(positionMs: Long): Result<Unit>
 fun stop()
 fun close()
}
