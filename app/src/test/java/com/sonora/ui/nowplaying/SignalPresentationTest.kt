package com.sonora.ui.nowplaying

import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.ClientStreamInfo
import com.sonora.core.audio.PlatformRouteInfo
import com.sonora.core.audio.RouteDevice
import com.sonora.core.audio.SourceStreamInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class SignalPresentationTest {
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
        assertEquals("USB DAC · USB Audio DAC", signal.outputName())
        assertEquals("Mixer 48k", signal.statusLabel())
        assertEquals("Android's output path converts the 96000 Hz client stream to the reported 48000 Hz hardware rate.", signal.rateExplanation())
    }
}
