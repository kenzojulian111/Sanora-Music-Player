package com.sonora.core.audio

/**
 * One managed PCM consumer. Implementations feed either AudioTrack or a raw
 * USB isochronous endpoint; the native decoder ring is the single producer
 * source for both.
 */
internal interface PcmOutput {
    val perfect: Boolean
    val actualEncoding: Int?
    val underruns: Int?
    val diagnosticsText: String
    fun clientInfo(): ClientStreamInfo
    fun refreshDiagnostics()
    fun start(plan: StreamPlan, deviceId: Int, burst: Int, record: (MixerRequest) -> Unit)
    fun pauseFeeder()
    fun flushForSeek()
    fun resumeFeeder()
    fun stop()
}
