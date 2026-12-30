package com.sonora.ui.nowplaying

import com.sonora.audio.HardwareDeviceClass
import com.sonora.audio.HardwareProfile
import com.sonora.audio.RouteConfidence
import com.sonora.core.audio.DeviceSettings
import com.sonora.core.audio.AudioSignalPathDiagnostics
import com.sonora.core.audio.ClientStreamInfo
import com.sonora.core.audio.PlatformRouteInfo
import com.sonora.core.audio.NativePipeline
import com.sonora.core.audio.RouteDevice
import com.sonora.core.audio.SourceStreamInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        assertEquals("AudioTrack (PCM)", signal.statusLabel())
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

    private val usb = HardwareProfile(12, HardwareDeviceClass.USB_DAC, "AB13X", listOf(48_000), listOf(2),
        confidence = RouteConfidence.ROUTED)
    private val opened = AudioSignalPathDiagnostics(
        source = SourceStreamInfo(96_000, 24, 2, 1_000_000, "audio/flac"),
        clientStream = ClientStreamInfo("AAudio", actualRate = 96_000, actualEncoding = "I24", sharingMode = "Exclusive"),
        platformRoute = PlatformRouteInfo(reportedHardwareRate = 96_000, profile = usb, bitPerfect = true,
            settings = DeviceSettings("usb", true)),
        pipeline = NativePipeline(0, 0, 0, 0, false, 0, 1.0, 8.6, 93),
        fallbackReason = "Media3 selected manually",
    )

    @Test fun deviceCapabilitiesOverrideAnApparentlyPerfectStreamAndHardwareMatch() {
        val warning = checkNotNull(opened.capabilityWarning())
        assertTrue("96 kHz / I24" in warning && "48 kHz / I16" in warning && "may resample" in warning)
        assertEquals(warning, opened.rateExplanation())
        assertEquals(null, opened.fidelityScore().score)
        assertEquals(BitPerfectEvidence.UNVERIFIED, opened.bitPerfectEvidence())
        assertEquals("Format reports differ", opened.fidelityLabel())
        val report = opened.report(null)
        assertTrue(report.findings.any { it.id == PathStatus.PLATFORM_CONVERSION_SUSPECTED && !it.verified })
        val text = report.exportText("test")
        assertTrue(warning in text)
        assertFalse("no conversion" in text || "AB13X" in text || "Media3" in text)
    }

    @Test fun routeFallbackDistinguishesPolicyCandidatesAndIgnoresStaleProfilesAfterSwitch() {
        assertEquals(12, opened.routeId())
        assertFalse(opened.routeIsCandidate())
        val candidate = opened.copy(platformRoute = opened.platformRoute.copy(profile = usb.copy(confidence = RouteConfidence.CANDIDATE)))
        assertTrue(candidate.routeIsCandidate())
        assertEquals("AB13X (candidate)", candidate.outputName())
        val switched = candidate.copy(clientStream = opened.clientStream.copy(routedDeviceId = 37),
            platformRoute = candidate.platformRoute.copy(devices = listOf(RouteDevice(37, 2, "Speaker", listOf(-1), emptyList(), emptyList()))))
        assertEquals(37, switched.routeId())
        assertFalse(switched.routeIsCandidate())
        assertEquals(37, switched.activeDevice()?.id)
        assertEquals(null, switched.capabilityWarning())
    }

    @Test fun encodingMismatchAloneIsEnoughAndClosedStreamIsNotCompared() {
        val signal = opened.copy(platformRoute = opened.platformRoute.copy(profile = usb.copy(supportedSampleRates = listOf(96_000))))
        assertTrue("may convert the format" in checkNotNull(signal.capabilityWarning()))
        assertEquals(null, signal.copy(clientStream = signal.clientStream.copy(streamState = "Closed")).capabilityWarning())
        assertEquals(null, signal.copy(clientStream = signal.clientStream.copy(actualEncoding = "2")).capabilityWarning())
        val mismatch = signal.copy(platformRoute = PlatformRouteInfo(reportedHardwareFormat = "2"))
        assertTrue("Hardware format reported: I16" in checkNotNull(mismatch.capabilityWarning()))
    }

    @Test fun runningDecoderAndActualTransportWinOverHistoricalFallback() {
        assertEquals("Native FLAC · AAudio (Oboe)", opened.transportLabel())
        val bridge = opened.copy(source = SourceStreamInfo(48_000, 16, 2, 123, "audio/opus"))
        assertEquals("MediaCodec PCM bridge · AAudio (Oboe)", bridge.transportLabel())
        assertTrue("MediaCodec PCM bridge" in bridge.report(null).exportText("test"))
        assertFalse("Native FLAC · libFLAC" in bridge.report(null).exportText("test"))
        val media = opened.copy(clientStream = ClientStreamInfo("Media3 fallback", actualRate = 44_100), pipeline = null)
        assertEquals("Media3", media.transportLabel())
        assertEquals("Stream not opened", opened.copy(clientStream = opened.clientStream.copy(streamState = "Closed")).transportLabel())
    }

    @Test fun audioTrackShowsLimitedTelemetryAndSeparatesStreamFlagsFromBatterySaver() {
        val signal = opened.copy(clientStream = ClientStreamInfo("AudioTrack", actualRate = 96_000, actualEncoding = "I24",
            requestedPerformanceMode = "None", actualPerformanceMode = "Power saving"), platformRoute = PlatformRouteInfo())
        assertEquals("Native FLAC · AudioTrack (PCM)", signal.transportLabel())
        assertEquals("AudioTrack: limited telemetry", signal.fidelityScore().label)
        assertEquals(null, signal.fidelityScore().score)
        val text = signal.report(null).exportText("test")
        assertTrue("requested: None · opened: Power saving" in text && "independent of Battery Saver" in text)
    }
    @org.junit.Test fun rawUsbEndpointIsObservedWithoutInventingAnAndroidRouteOrSession() {
        val signal = com.sonora.core.audio.AudioSignalPathDiagnostics(
            clientStream = com.sonora.core.audio.ClientStreamInfo(backend = "USB isochronous",
                actualRate = 96000, actualEncoding = "I24", streamState = "Playing",
                usbDeviceId = 11, outputDeviceName = "USB DAC", actualValidBits = 24))
        org.junit.Assert.assertTrue(signal.hasObservedOutput())
        org.junit.Assert.assertFalse(signal.routeIsCandidate())
        org.junit.Assert.assertEquals("USB DAC", signal.outputName())
        org.junit.Assert.assertNull(signal.clientStream.routedDeviceId)
        org.junit.Assert.assertNull(signal.clientStream.sessionId)
        org.junit.Assert.assertFalse(signal.copy(clientStream = signal.clientStream.copy(streamState = "Closed")).hasObservedOutput())
    }
    @Test fun platformFallbackCannotClaimBitPerfectEvenWithMatchingClientAndReportedRate() {
        val signal = AudioSignalPathDiagnostics(
            source = SourceStreamInfo(96000, 24, 2, 1000000, "audio/flac"),
            clientStream = ClientStreamInfo(backend = "AAudio", actualRate = 96000,
                actualEncoding = "I24", sharingMode = "Exclusive"),
            platformRoute = PlatformRouteInfo(reportedHardwareRate = 96000, bitPerfect = true),
            fallbackReason = "Android platform output; USB direct unavailable; bit-perfect unverified")
        assertEquals(BitPerfectEvidence.UNVERIFIED, signal.bitPerfectEvidence())
        assertEquals("Compatibility output", signal.fidelityLabel())
        val estimate = signal.fidelityScore()
        assertEquals(null, estimate.score)
        assertEquals("Compatibility output", estimate.label)
        assertEquals("Unverified", estimate.badge)
    }
}
