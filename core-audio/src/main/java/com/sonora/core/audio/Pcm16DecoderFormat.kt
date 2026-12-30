package com.sonora.core.audio

import android.media.AudioFormat

internal fun requireLossyBridgeCodec(mime: String) {
    require(mime.lowercase() in setOf(
        "audio/mpeg", "audio/opus", "audio/mp4a-latm", "audio/aac", "audio/vorbis",
        "audio/3gpp", "audio/amr-wb", "audio/ac3", "audio/eac3", "audio/eac3-joc", "audio/ac4",
    )) { "Codec $mime must use the Media3 path instead of the lossy PCM16 bridge" }
}

/** Reject a decoder format change before any bytes enter the fixed PCM16 JNI writer. */
internal fun requirePcm16Output(rate: Int, channels: Int, encoding: Int, source: SourceStreamInfo) {
    require(encoding == AudioFormat.ENCODING_PCM_16BIT) {
        "PCM bridge requires signed PCM16; decoder returned encoding $encoding"
    }
    require(rate == source.sampleRate && channels == source.channels) {
        "PCM decoder changed layout to $rate Hz / $channels channels; expected ${source.sampleRate} Hz / ${source.channels}"
    }
}
