package com.sonora.core.audio.usb

import org.junit.Assert.*
import org.junit.Test

class UsbQuirksTest {
    private val raw = ab13xDescriptors()
    private val d = UsbAudioDescriptorParser.parse(raw)
    private val stream = d.playbackStreams.single()
    private val device = UsbAudioDeviceInfo(7, 31, 0x0b21, null, null, null, true, d, UsbSpeed.FULL,
        read = UsbDescriptorRead.Ready(raw))
    private val key = requireNotNull(UsbInterfaceIdentity.from(device, stream))
    private val rule = UsbQuirk("Synthetic fixture only", disableFeatureUnit = true, settleMs = 5)
    private val table = UsbQuirkTable(mapOf(key to rule))

    @Test fun defaultIsEmptyAndEveryIdentityFieldMatters() {
        assertNull(UsbQuirkTable.production.lookup(device, stream))
        assertEquals(0x0100, key.revision)
        assertEquals(rule, table.lookup(device.copy(deviceId = 88, attachmentId = 99), stream))
        for (other in listOf(key.copy(revision = 0x0101), key.copy(uac = 0x0200), key.copy(speed = UsbSpeed.HIGH),
            key.copy(vendor = 7), key.copy(product = 8), key.copy(number = 2), key.copy(alternate = 2),
            key.copy(endpoint = 4), key.copy(descriptorSha256 = "different"))) {
            assertNull(UsbQuirkTable(mapOf(other to rule)).lookup(device, stream))
        }
        assertNull(table.lookup(device.copy(hasPermission = false), stream))
        assertNull(table.lookup(device.copy(read = UsbDescriptorRead.Ready(raw.copyOf(8))), stream))
        assertNull(table.lookup(device.copy(read = UsbDescriptorRead.Ready(raw.clone().apply { this[19] = 0 })), stream))
    }

    @Test fun cannotOverrideSourceRateOrInventAControl() {
        val choice = UsbRatePlan.choose(device, 48_000, quirks = table)!!
        assertEquals(rule, choice.quirk)
        assertNull(UsbRatePlan.choose(device, 44_100, quirks = table))
        assertFalse(rule.target(UsbProbeTarget.select(d)).needsControl)
        assertFalse(stream.validClockTopology(device, UsbFeedbackEncoding.Q10_14))
        assertThrows(IllegalArgumentException::class.java) { rule.copy(evidence = " ") }
        assertThrows(IllegalArgumentException::class.java) { rule.copy(settleMs = 101) }
    }

    @Test fun preferredAlternateIsCheckedForBandwidthAndPrecision() {
        val alt = stream.copy(altSetting = 2)
        val desc = d.copy(streams = listOf(stream, alt), interfaces = d.interfaces + UsbInterfaceDescriptor(1, 2, 1, 2, 0))
        val catalog = UsbQuirkTable(mapOf(key.copy(alternate = 2) to rule.copy(preferAlternate = true)))
        fun pick(candidate: UsbAudioStream) = UsbRatePlan.choose(device.copy(descriptors = desc.copy(streams = listOf(stream, candidate))),
            48000, 16, catalog)!!.stream.altSetting
        assertEquals(2, pick(alt))
        assertEquals(1, pick(alt.copy(maxPacketSize = 191)))
        assertEquals(1, pick(alt.copy(formats = listOf(alt.formats.single().copy(subslotSize = 3, bitResolution = 24)))))
    }

    @Test fun feedbackWidthCannotExceedCapacityOrContradictSpeed() {
        val explicit = stream.copy(synchronization = 1, declaredEndpointCount = 2, isoEndpointCount = 2,
            feedbackEndpointAddress = 0x84, synchAddress = 0x84, feedbackInterval = 1, feedbackRefresh = 3,
            feedbackSynchAddress = 0, feedbackAttributes = 0x11, feedbackMaxPacketSize = 4)
        assertFalse(explicit.validClockTopology(device))
        assertTrue(explicit.validClockTopology(device, UsbFeedbackEncoding.Q10_14))
        assertFalse(explicit.validClockTopology(device, UsbFeedbackEncoding.Q16_16))
        assertFalse(explicit.copy(feedbackMaxPacketSize = 2).validClockTopology(device, UsbFeedbackEncoding.Q10_14))
    }
}
