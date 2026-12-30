package com.sonora.core.audio

import org.junit.Assert.assertThrows
import org.junit.Test

class Pcm16DecoderFormatTest {
    private val source = SourceStreamInfo(48000, 16, 2)

    @Test fun acceptsOnlyThePcm16LayoutUnderstoodByJni() {
        requirePcm16Output(48000, 2, 2, source)
        for (encoding in listOf(4, 21, 22)) {
            assertThrows(IllegalArgumentException::class.java) { requirePcm16Output(48000, 2, encoding, source) }
        }
        assertThrows(IllegalArgumentException::class.java) { requirePcm16Output(44100, 2, 2, source) }
        assertThrows(IllegalArgumentException::class.java) { requirePcm16Output(48000, 1, 2, source) }
    }

    @Test fun losslessCodecCannotReachPcm16BridgeDespiteContainerHints() {
        for (mime in listOf("audio/alac", "audio/flac", "audio/raw", "audio/wav", "audio/aiff")) {
            assertThrows(IllegalArgumentException::class.java) { requireLossyBridgeCodec(mime) }
        }
        requireLossyBridgeCodec("audio/mpeg")
        requireLossyBridgeCodec("audio/opus")
    }
}
