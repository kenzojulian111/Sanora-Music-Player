package com.sonora.core.audio

/** Constructed by JNI under the C++ control mutex. No report-text parsing or mixed generations. */
internal class NativeSnapshot(values: LongArray, text: Array<String>) {
    val state = EngineState.entries.getOrElse(values[0].toInt()) { EngineState.Error }
    val source = SourceStreamInfo(values[1].toInt(), values[2].toInt(), values[3].toInt(), values[4], "audio/flac")
    val progress = PlaybackProgress(values[5], values[6], values[4], values[7], values[8], values[9], values[19] != 0L)
    val client = ClientStreamInfo(
        backend = if (values[21] != 0L) "AudioTrack" else "AAudio",
        requestedRate = values[23].positive(),
        actualRate = values[10].positive(),
        requestedEncoding = encodingName(values[24].positive()), actualEncoding = text[2].known(),
        channels = values[11].positive(), sharingMode = text[3].known(),
        sessionId = values[12].positive(), routedDeviceId = values[13].positive(),
        requestedChannels = source.channels, actualChannels = values[11].positive(),
        requestedSharingMode = if (values[21] != 0L) null else if (values[20] != 0L) "Shared" else "Exclusive",
        streamState = text[1].known(),
        requestedPerformanceMode = if (values[22] != 0L) "LowLatency" else "None", actualPerformanceMode = text[4].known(),
    )
    val xrunCount = values[14].takeIf { it >= 0 }?.toInt()
    val starvationCount = values[15].toInt()
    val decodeErrorCount = values[16].toInt()
    val hardwareRate = values[17].positive()
    val hardwareChannels = values[18].positive()
    val hardwareFormat = text[5].known()
    val detail = text[0]
    val pipeline = NativePipeline(values[25].toInt(), values[26].toInt(), values[27].toInt(), values[28].toInt(),
        values[29] == 1L, values[30].toInt(), values[31]/1e6, values[32]/100.0, values[33].toInt())

    private fun Long.positive() = takeIf { it > 0 }?.toInt()
    private fun String.known() = takeUnless { it.isEmpty() || it == "none" || it == "Unspecified" }
}
