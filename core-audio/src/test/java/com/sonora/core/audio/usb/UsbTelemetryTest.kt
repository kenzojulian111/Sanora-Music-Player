package com.sonora.core.audio.usb

import org.junit.Assert.*
import org.junit.Test

class UsbTelemetryTest {
    private val stream = UsbAudioDescriptorParser.parse(ab13xDescriptors()).playbackStreams.single()
    private val choice = UsbRateChoice(stream, stream.formats.single(), 48_000)
    private val stats = IntArray(36).apply { this[1] = 17; this[2] = 1; this[7] = 16; this[34] = 16 }

    @Test fun onlyDisplayACurrentTransportWithCompletions() {
        assertNull(usbOverview(choice, stats.copyOf(18), null))
        assertNull(usbOverview(choice, stats.apply { this[2] = 0 }, null))
    }

    @Test fun silentTransfersStillCountAsInFlightWhenSourceIsEmpty() {
        val empty = UsbFrameClock(0, 384, 384, 384, 0, 384, 384, 48_000, false)
        val report = requireNotNull(usbOverview(choice, stats, empty))
        assertTrue(report.contains("VERIFIED · URB 16/16"))
        assertTrue(report.contains("ESTIMATED · Queued source PCM 0 ms"))
        assertTrue(empty.report().contains("Queued source PCM 0 (0 ms)"))
    }

    @Test fun overviewSeparatesReadbackDescriptorAndEstimates() {
        val clock = UsbFrameClock(0, 12_000, 6528, 384, 0, 384, 384, 48000, false)
        val report = requireNotNull(usbOverview(choice, stats, clock))
        assertTrue(report.contains("VERIFIED · usbfs · GET_CUR 48000 Hz"))
        assertTrue(report.contains("REPORTED · UAC 1.0 · S16LE · 2 ch · Adaptive"))
        assertTrue(report.contains("ESTIMATED · Queued source PCM 128 ms"))
        assertFalse(report.contains("Mixer"))
        val async = choice.copy(stream = stream.copy(synchronization = 1))
        assertTrue(usbOverview(async, stats, null)!!.contains("UNAVAILABLE · Feedback"))
        stats[32] = 48_003_001
        assertTrue(usbOverview(async, stats, null)!!.contains("ESTIMATED · Feedback 48003.001 Hz"))
    }
}
