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
    @Test fun lossyMimeAndExtensionSelectBridge() {
        assertTrue(EngineRouting.isLossy("audio/mpeg", null))
        assertTrue(EngineRouting.isLossy("audio/mp3", null))
        assertTrue(EngineRouting.isLossy("audio/ogg; codecs=opus", null))
        assertTrue(EngineRouting.isLossy("audio/opus", "track.bin"))
        assertTrue(EngineRouting.isLossy("audio/aac", "track.bin"))
        assertTrue(EngineRouting.isLossy(null, "TRACK.MP3"))
        assertTrue(EngineRouting.isLossy(null, "track.opus"))
        assertFalse(EngineRouting.isLossy(null, "track.m4a"))
        assertFalse(EngineRouting.isLossy("audio/mp4", "track.bin"))
        assertTrue(EngineRouting.isLossy(null, "track.webm"))
    }
    @Test fun alacAndAmbiguousMp4ContainersAlwaysStayOutsidePcm16Bridge() {
        for (mime in listOf(null, "audio/alac", "audio/x-alac", "audio/mp4", "audio/mp4; codecs=alac", "audio/x-m4a")) {
            for (name in listOf("track.m4a", "TRACK.MP4", "track.alac")) {
                assertFalse("$mime / $name", EngineRouting.isLossy(mime, name))
            }
        }
        assertFalse(EngineRouting.isLossy("audio/mp4; codecs=alac", "track.bin"))
        assertFalse(EngineRouting.isLossy("audio/aiff", "track.aiff"))
        assertFalse(EngineRouting.isLossy("audio/x-aiff", "track.bin"))
    }
    @Test fun losslessIsNeverLossyEvenWithContainerMime() {
        assertFalse(EngineRouting.isLossy("audio/ogg", "track.flac"))
        assertFalse(EngineRouting.isLossy("audio/flac", "track.ogg"))
        assertFalse(EngineRouting.isLossy("audio/mp4", "track.alac"))
        assertFalse(EngineRouting.isLossy(null, "track.wav"))
        assertFalse(EngineRouting.isLossy("audio/wav", "track.bin"))
        assertFalse(EngineRouting.isLossy(null, "track.ape"))
        assertFalse(EngineRouting.isLossy(null, null))
        assertFalse(EngineRouting.isLossy("application/octet-stream", "track.bin"))
    }
    @Test fun bridgeRoutingKeepsYtmAndDriveOnMedia3() {
        fun route(ytm: Boolean = false, drive: Boolean = false, addon: Boolean = false, mime: String = "", local: Boolean = false, force: Boolean = false) =
            EngineRouting.useBridge(force, ytm, drive, addon, mime, local)
        // Local lossy and non-FLAC addons take the bridge.
        assertTrue(route(local = true))
        assertTrue(route(addon = true, mime = "audio/aac"))
        assertTrue(route(addon = true, mime = "audio/ogg; codecs=opus"))
        assertFalse(route(addon = true, mime = "audio/mp4"))
        assertFalse(route(addon = true, mime = "audio/mp4; codecs=alac"))
        assertFalse(route(addon = true, mime = "audio/mp4; codecs=mp4a.40.2"))
        // Exclusions always win over the local/addon hints.
        assertFalse(route(ytm = true, local = true))
        assertFalse(route(ytm = true, addon = true, mime = "audio/opus"))
        assertFalse(route(drive = true, local = true))
        assertFalse(route(force = true, local = true))
        assertFalse(route(addon = true, mime = "audio/flac"))
        assertFalse(route(addon = true, mime = "application/octet-stream"))
        assertFalse(route(local = false))
    }
}
