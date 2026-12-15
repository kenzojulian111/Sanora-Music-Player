package com.sonora.ui.nowplaying

import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.ClientStreamInfo
import com.sonora.core.audio.PlatformRouteInfo
import com.sonora.core.audio.RouteDevice
import com.sonora.core.audio.SourceStreamInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import com.sonora.ui.isHiResFlac

class SignalPresentationTest {
    @Test fun closedStreamKeepsHistoricalRateWithoutAnActiveFidelityBadge() {
        val signal = AudioSignalPathDiagnostics(source = SourceStreamInfo(96000, 24),
            clientStream = ClientStreamInfo("AudioTrack", actualRate = 96000, streamState = "Closed"))
        assertEquals("Stream closed", signal.fidelityLabel())
    }

    @Test fun labelsIdentifyOnlyTheReportedActiveRouteAndDoNotInferHardwareRate() {
        val signal = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(96_000, 24, 2, 1_000_000, "audio/flac"),
            clientStream = ClientStreamInfo(backend = "AudioTrack", actualRate = 96_000, routedDeviceId = 3, sharingMode = "Shared"),
            platformRoute = PlatformRouteInfo(devices = listOf(RouteDevice(4, 2, "Built-in speaker", emptyList(), emptyList(), emptyList()))),
        )
        assertEquals("Output not reported", signal.outputName())
        assertEquals("Direct PCM", signal.statusLabel())
        assertEquals("Hardware rate is not reported. Android AudioFlinger may resample; the primary rate hint does not verify the active mixer or hardware rate.", signal.rateExplanation())
    }

    @Test fun reportedConversionAndUsbRoutingAreDescribedWithoutBitPerfectClaims() {
        val signal = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(96_000, 24, 2, 1_000_000, "audio/flac"),
            clientStream = ClientStreamInfo(backend = "AAudio", actualRate = 96_000, actualEncoding = "I32", routedDeviceId = 12, sharingMode = "Exclusive"),
            platformRoute = PlatformRouteInfo(devices = listOf(RouteDevice(12, 11, "USB Audio DAC", emptyList(), emptyList(), emptyList())), reportedHardwareRate = 48_000),
        )
        assertEquals("USB audio · USB Audio DAC", signal.outputName())
        assertEquals("Reported 48k", signal.statusLabel())
        assertEquals("Client 96000 Hz · reported hardware 48000 Hz. Conversion stage unknown.", signal.rateExplanation())
    }

    @Test fun mixerReadbackDescribesPreferenceAndCannotHideDownsampling() {
        val signal = AudioSignalPathDiagnostics(source = SourceStreamInfo(96000, 24),
            clientStream = ClientStreamInfo("AudioTrack", actualRate = 96000),
            platformRoute = PlatformRouteInfo(tier = 1, bitPerfect = true))
        assertEquals("Bit-perfect preference confirmed", signal.fidelityLabel())
        val adapted = signal.copy(source = SourceStreamInfo(192000, 24), platformRoute = signal.platformRoute.copy(tier = 4))
        assertEquals("SONORA downsampling", adapted.fidelityLabel())
        assertEquals("SONORA downsampling · 192000 → 96000 Hz", adapted.conversion())
    }

    @Test fun highResolutionMarkRequiresVerifiedSourcePrecisionAndRate() {
        assertEquals(true, isHiResFlac("audio/x-flac", 24, 96000))
        assertEquals(true, isHiResFlac("application/FLAC", 32, 192000))
        assertEquals(false, isHiResFlac("audio/flac", 24, 48000))
        assertEquals(false, isHiResFlac("audio/flac", 16, 96000))
        assertEquals(false, isHiResFlac("audio/flac", null, 96000))
        assertEquals(false, isHiResFlac("audio/mpeg", 24, 96000))
    }

    @Test fun twoConversionsOverrideAnUnverifiedPerfectRoute() {
        val signal = AudioSignalPathDiagnostics(source = SourceStreamInfo(192000, 24),
            clientStream = ClientStreamInfo("AudioTrack", actualRate = 96000),
            platformRoute = PlatformRouteInfo(reportedHardwareRate = 48000, bitPerfect = true))
        assertEquals("Rate mismatch", signal.fidelityLabel())
        assertEquals("Source → client · 192000 → 96000 Hz\nClient → reported hardware · 96000 → 48000 Hz\nConversion stage unknown", signal.conversion())
        assertEquals(null, signal.copy(source = null, platformRoute = PlatformRouteInfo(primaryRateHint = 48000)).conversion())
    }
}
