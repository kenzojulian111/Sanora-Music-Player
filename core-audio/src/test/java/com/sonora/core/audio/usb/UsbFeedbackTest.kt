package com.sonora.core.audio.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbFeedbackTest {
    // Synthetic UAC1 profile. Change USB identity, add a dedicated sync IN on the same
    // alternate and link it explicitly. No assumptions about AB13X beyond the fixture.
    private fun synthetic(high: Boolean = false): UsbAudioDeviceInfo {
        val b = ab13xDescriptors().apply {
            this[8] = 0x34
            this[9] = 0x12
            this[0x14] = 0xe3.toByte()
            this[0x78] = 2
            this[0x92] = 0x05
            this[0x97] = 0x84.toByte()
        }
        val sync = if (high) byteArrayOf(9,5,0x84.toByte(),0x11,4,0,4,0,0)
            else byteArrayOf(9,5,0x84.toByte(),0x01,3,0,1,3,0)
        val raw = b.copyOfRange(0,0x9f) + sync + b.copyOfRange(0x9f,b.size)
        val d = UsbAudioDescriptorParser.parse(raw)
        return UsbAudioDeviceInfo(7, 0x1234, 0x0b21, null, null, null, true, d,
            if (high) UsbSpeed.HIGH else UsbSpeed.FULL)
    }

    @Test fun confirmedUac1PairsRequireTheWireWidthAndTheMeasuredSpeed() {
        for (high in listOf(false, true)) {
            val info = synthetic(high)
            val stream = requireNotNull(UsbRatePlan.choose(info,48_000)).stream
            assertEquals(0x84,stream.synchAddress)
            assertEquals(stream.synchAddress,stream.feedbackEndpointAddress)
            assertEquals(if (high) 4 else 3,stream.feedbackMaxPacketSize)
            assertEquals(if (high) 0 else 3,stream.feedbackRefresh)
            assertNotNull(UsbProbeTarget.select(info.descriptors,stream))
            assertNull(UsbRatePlan.choose(info.copy(speed = if (high) UsbSpeed.FULL else UsbSpeed.HIGH),48_000))
            assertNull(UsbRatePlan.choose(info,44_100))
            assertNull(UsbRatePlan.choose(info.copy(speed = UsbSpeed.UNKNOWN),48_000))
        }
    }

    @Test fun noAmbiguousOrImplicitEndpointsAndNoOverBandwidth() {
        val info = synthetic()
        val out = info.descriptors.playbackStreams.single()
        val mic = info.descriptors.captureStreams.single()
        fun choose(stream: UsbAudioStream) = UsbRatePlan.choose(
            info.copy(descriptors = info.descriptors.copy(streams = listOf(stream, mic))), 48_000,
        )
        val invalid = listOf(
            out.copy(synchAddress = 0), out.copy(synchAddress = 0x85), out.copy(feedbackEndpointAddress = 4),
            out.copy(synchAddress = 0x83, feedbackEndpointAddress = 0x83), out.copy(feedbackAttributes = 0x21),
            out.copy(feedbackAttributes = 0x05), out.copy(feedbackSynchAddress = 3), out.copy(feedbackRefresh = 0),
            out.copy(feedbackRefresh = 10), out.copy(feedbackInterval = 2), out.copy(feedbackMaxPacketSize = 0x803),
            out.copy(isoEndpointCount = 3), out.copy(declaredEndpointCount = 1), out.copy(synchronization = 2),
            out.copy(maxPacketSize = 192), out.copy(maxPacketSize = 195),
        )
        invalid.forEach { assertNull(choose(it)) }
        assertNotNull(choose(out.copy(maxPacketSize = 196)))
    }

    @Test fun reportDistinguishesMeasuredFeedbackFromNominalAndUsesActualQueueDepth() {
        val stream = synthetic().descriptors.playbackStreams.single()
        val stats = IntArray(36)
        stats[34] = 16
        stats[35] = 8
        assertEquals(21, stats.muteDrainSlots())
        stats[34] = 8
        stats[35] = 4
        assertEquals(15, stats.muteDrainSlots())
        assertTrue(usbFeedbackReport(stream, stats).contains("UNAVAILABLE"))
        stats[32] = 48_001_230
        assertTrue(usbFeedbackReport(stream, stats).contains("ESTIMATED · Filtered feedback 48001.23 Hz"))
        val adaptive = UsbAudioDescriptorParser.parse(ab13xDescriptors()).playbackStreams.single()
        assertFalse(usbFeedbackReport(adaptive, stats).contains("48001"))
    }
}
