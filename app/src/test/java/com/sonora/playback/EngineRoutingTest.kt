package com.sonora.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineRoutingTest {
    @Test fun flacMimeSelectsNativeWithoutReadingHeader() {
        var read = false
        assertTrue(EngineRouting.prefersNative("audio/flac", "track.bin") { read = true; false })
        assertFalse(read)
        assertTrue(EngineRouting.prefersNative("audio/x-flac", null) { false })
        assertTrue(EngineRouting.prefersNative("application/flac; codecs=flac", null) { false })
    }
    @Test fun extensionIsCaseInsensitiveAndDoesNotNeedHeader() {
        assertTrue(EngineRouting.prefersNative(null, "TRACK.FLAC") { error("unnecessary read") })
    }
    @Test fun magicIdentifiesFlacWithoutMimeOrExtension() {
        assertTrue(EngineRouting.prefersNative("audio/mpeg", "track.bin") { true })
        assertFalse(EngineRouting.prefersNative(null, "track.bin") { false })
    }
}
