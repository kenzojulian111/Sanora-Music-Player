package com.sonora.ui.nowplaying

import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.ClientStreamInfo
import com.sonora.core.audio.DeviceSettings
import com.sonora.core.audio.PlatformRouteInfo
import com.sonora.core.audio.NativePipeline
import com.sonora.core.audio.RouteDevice
import com.sonora.core.audio.SourceStreamInfo
import com.sonora.core.audio.usb.DirectUsbStatus
import com.sonora.core.audio.usb.UsbAccessState
import org.junit.Assert.assertEquals
import org.junit.Test
import com.sonora.ui.isHiResFlac

class SignalPresentationTest {
    @Test fun directUsbUsesItsOwnRateAndNeverInheritsAndroidBitPerfectOrMixerEvidence() {
        val signal = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(96000, 24, 2, mimeType = "audio/flac"),
            clientStream = ClientStreamInfo("Direct USB (UAC)", actualRate = 48000, actualEncoding = "I16",
                sharingMode = "Exclusive", channels = 2, streamState = "Playing"),
            platformRoute = PlatformRouteInfo(candidateName = "Speaker", reportedHardwareRate = 44100,
                settings = DeviceSettings("usb", locked = true), bitPerfect = true),
            pipeline = NativePipeline(0, 0, 0, 0, false, 0, 1.0, 8.6, 93),
        )
        assertEquals("Direct USB (UAC)", signal.outputName())
        assertEquals("Native FLAC · Direct USB (UAC)", signal.engineName())
        assertEquals("Source → USB · 96000 → 48000 Hz", signal.conversion())
        assertEquals("USB rate mismatch", signal.fidelityLabel())
        val report = signal.report(null)
        val text = report.exportText("QA")
        assertEquals(true, text.contains("Unexpected USB rate mismatch"))
        assertEquals(false, text.contains("USB resampling"))
        assertEquals(false, text.contains("Bypassed (user-space USB)"))
        assertEquals(true, text.contains("User-space USB transport active"))
        assertEquals(true, text.contains("UNAVAILABLE · AudioFlinger unverified"))
        assertEquals(true, text.contains("UNAVAILABLE · Electrical output at the DAC is not measured"))
        assertEquals(true, text.contains("Precision reduced · 24 → 16 bits"))
        assertEquals(false, text.contains("no conversion"))
        assertEquals(false, text.contains("44100 Hz"))
        assertEquals(false, report.findings.any { it.id == PathStatus.PLATFORM_CONVERSION_SUSPECTED })
        val matching = signal.copy(source = SourceStreamInfo(48000, 16, 2, mimeType = "audio/flac"),
            platformRoute = signal.platformRoute.copy(reportedHardwareRate = 48000))
        assertEquals(BitPerfectEvidence.UNVERIFIED, matching.bitPerfectEvidence())
        assertEquals(null, matching.fidelityScore().score)
        assertEquals("Direct USB (UAC)", matching.fidelityLabel())
        assertEquals(false, matching.rateExplanation().contains("AudioFlinger"))
        assertEquals(true, matching.rateExplanation().contains("SRC OFF"))
        val blocked = AudioSignalPathDiagnostics(usbOutputBlocked = true, detail = "No Direct USB format for 44100 Hz")
        assertEquals("Direct USB blocked", blocked.outputName())
        val refusal = blocked.report(null).exportText("QA")
        assertEquals(true, refusal.contains("No Direct USB format for 44100 Hz"))
        assertEquals(false, refusal.contains("User-space USB transport active"))
        val disconnected = matching.copy(clientStream = matching.clientStream.copy(streamState = "Disconnected"))
        assertEquals("USB stream closed", disconnected.outputName())
        assertEquals(false, disconnected.usbOpen)
        assertEquals(false, disconnected.report(null).exportText("QA").contains("User-space USB transport active"))
    }

    @Test fun usbOpeningNeverSurfacesAnActivePathEvenWhenTheRateWasAlreadySelected() {
        val signal = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(48000, 16, 2),
            clientStream = ClientStreamInfo("Direct USB (UAC)", requestedRate = 48000, actualRate = 48000,
                streamState = "Opening"),
        )
        val report = signal.report(null)
        assertEquals(false, signal.usbOpen)
        assertEquals("Opening Direct USB", signal.outputName())
        assertEquals("Opening Direct USB", signal.fidelityLabel())
        assertEquals(false, report.findings.any { it.id == PathStatus.SOURCE_RATE_STREAM_OPENED })
        val text = report.exportText("QA")
        assertEquals(true, text.contains("REPORTED · Requested · 48000 Hz"))
        assertEquals(false, text.contains("Opened ·"))
        assertEquals(false, text.contains("User-space USB transport active"))
        assertEquals(false, text.contains("SRC OFF"))
    }

    @Test fun hardwareOptInNeedsAnIdleGrantedPlaybackDeviceWithMasterVolume() {
        val ready = DirectUsbStatus(hardwareAvailable = true)
        val standby = UsbAccessState.GrantedStandby("DAC", "001F:0B21")
        assertEquals(false, ready.hardwareRequested)
        assertEquals(true, ready.canOptIntoHardware(standby, testsRunning = false))
        assertEquals(false, ready.canOptIntoHardware(standby, testsRunning = true))
        listOf(ready.copy(enabled = false), ready.copy(hardwareAvailable = false), ready.copy(active = true),
            ready.copy(busy = true), ready.copy(switching = true)).forEach {
            assertEquals(false, it.canOptIntoHardware(standby, testsRunning = false))
        }
        listOf(UsbAccessState.NoDevice, UsbAccessState.PermissionRequired("DAC", ""),
            UsbAccessState.PermissionDenied("DAC", ""), UsbAccessState.Active("DAC", ""),
            UsbAccessState.Switching("DAC", ""), UsbAccessState.Error("usb", "Busy", true)).forEach {
            assertEquals(false, ready.canOptIntoHardware(it, testsRunning = false))
        }
    }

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

    @Test fun mixerReadbackDescribesPreferenceAndCannotHideRateMismatch() {
        val signal = AudioSignalPathDiagnostics(source = SourceStreamInfo(96000, 24),
            clientStream = ClientStreamInfo("AudioTrack", actualRate = 96000),
            platformRoute = PlatformRouteInfo(tier = 1, bitPerfect = true))
        assertEquals("Bit-perfect preference confirmed", signal.fidelityLabel())
        val adapted = signal.copy(source = SourceStreamInfo(192000, 24), platformRoute = signal.platformRoute.copy(tier = 4))
        assertEquals("Rate mismatch", adapted.fidelityLabel())
        assertEquals("Source → client · 192000 → 96000 Hz", adapted.conversion())
    }

    @Test fun fidelityScoreIsFullOnlyForAnUnmodifiedConfirmedSourceRatePath() {
        val pure = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(96000, 24, 2, 1_000_000, "audio/flac"),
            clientStream = ClientStreamInfo(backend = "AAudio", actualRate = 96000, actualEncoding = "I24", sharingMode = "Exclusive"),
            platformRoute = PlatformRouteInfo(reportedHardwareRate = 96000, bitPerfect = true),
            pipeline = NativePipeline(0, 0, 0, 0, dither = false, filters = 0, preamp = 1.0, beta = 8.6, cutoffPercent = 93),
        )
        val estimate = pure.fidelityScore()
        assertEquals(100, estimate.score)
        assertEquals("Pure", estimate.badge)
        assertEquals(emptyList<Pair<String, Int>>(), estimate.deductions)
    }

    @Test fun fidelityScoreDeductsOnlyObservedDeviations() {
        val modified = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(96000, 24, 2, 1_000_000, "audio/flac"),
            clientStream = ClientStreamInfo(backend = "AAudio", actualRate = 96000, actualEncoding = "I24", sharingMode = "Shared"),
            platformRoute = PlatformRouteInfo(reportedHardwareRate = 48000, gain = 0.5, eqSlot = 1),
            pipeline = NativePipeline(0, 0, 0, 0, dither = true, filters = 3, preamp = 0.8, beta = 8.6, cutoffPercent = 93),
        )
        val estimate = modified.fidelityScore()
        // hardware mismatch 15 + EQ 10 + shared mixer 10 + gain 5 + dither 3 = 43
        assertEquals(57, estimate.score)
        assertEquals("Reduced fidelity", estimate.label)
        assertEquals("Converted", estimate.badge)
        assertEquals(43, estimate.deductions.sumOf { it.second })
    }

    @Test fun fidelityScoreWorksForMedia3StreamedSourcesLikeYtm() {
        val ytm = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(44100, null, 2, 1_000_000, "audio/mp4a-latm"),
            clientStream = ClientStreamInfo(backend = "Media3 fallback", actualRate = 44100, actualEncoding = "I16", channels = 2),
            platformRoute = PlatformRouteInfo(eqSlot = 1),
        )
        val estimate = ytm.fidelityScore()
        // Missing precision, sharing and hardware-rate data leaves the score unverified.
        assertEquals(null, estimate.score)
        assertEquals("Incomplete telemetry", estimate.label)
        assertEquals("Unverified", estimate.badge)
        assertEquals(26, estimate.deductions.sumOf { it.second })
    }

    @Test fun fidelityScoreHasNoScoreWithoutAnOpenStream() {
        val closed = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(96000, 24),
            clientStream = ClientStreamInfo("AudioTrack", actualRate = 96000, streamState = "Closed"),
        )
        val estimate = closed.fidelityScore()
        assertEquals(null, estimate.score)
        assertEquals("Unverified", estimate.badge)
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
