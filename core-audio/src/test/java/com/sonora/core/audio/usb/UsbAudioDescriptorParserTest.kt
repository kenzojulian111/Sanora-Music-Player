package com.sonora.core.audio.usb

import org.junit.Assert.*
import org.junit.Test

class UsbAudioDescriptorParserTest {
    private fun bytes(vararg parts: IntArray): ByteArray = parts.flatMap { it.toList() }.map { it.toByte() }.toByteArray()

    /** UAC1 stereo 24-bit playback DAC: 44.1/48/96 kHz, Feature Unit with volume. */
    private val uac1Dac = bytes(
        intArrayOf(0x09, 0x04, 0x00, 0x00, 0x00, 0x01, 0x01, 0x00, 0x00), // AC interface
        intArrayOf(0x09, 0x24, 0x01, 0x00, 0x01, 0x0A, 0x00, 0x01, 0x01), // AC header, bcdADC 1.00
        intArrayOf(0x0C, 0x24, 0x02, 0x01, 0x01, 0x01, 0x00, 0x02, 0x03, 0x00, 0x00, 0x00), // input terminal
        intArrayOf(0x09, 0x24, 0x03, 0x02, 0x03, 0x01, 0x00, 0x01, 0x00), // output terminal (speaker)
        intArrayOf(0x09, 0x24, 0x06, 0x03, 0x02, 0x01, 0x03, 0x02, 0x00), // feature unit: master mute+vol
        intArrayOf(0x09, 0x04, 0x01, 0x00, 0x00, 0x01, 0x02, 0x00, 0x00), // AS interface alt 0
        intArrayOf(0x09, 0x04, 0x01, 0x01, 0x01, 0x01, 0x02, 0x00, 0x00), // AS interface alt 1
        intArrayOf(0x07, 0x24, 0x01, 0x01, 0x01, 0x01, 0x00), // AS general, PCM
        intArrayOf(0x11, 0x24, 0x02, 0x01, 0x02, 0x03, 0x18, 0x03,
            0x44, 0xAC, 0x00, 0x80, 0xBB, 0x00, 0x00, 0x77, 0x01), // format I: 3 rates
        intArrayOf(0x09, 0x05, 0x01, 0x01, 0xC0, 0x00, 0x01, 0x00, 0x00), // iso OUT endpoint
        intArrayOf(0x07, 0x25, 0x01, 0x00, 0x00, 0x00, 0x00), // CS endpoint
    )

    @Test fun parsesUac1PlaybackDac() {
        val d = UsbAudioDescriptorParser.parse(uac1Dac)
        assertTrue(d.isAudioDevice)
        assertFalse(d.isUac2)
        assertEquals(0x0100, d.control?.version)
        assertEquals(2, d.control?.terminals?.size)
        assertEquals(2, d.control?.terminals?.first { it.direction == UsbAudioTerminal.Direction.INPUT }?.channels)
        val feature = d.control?.featureUnits?.single()
        assertNotNull(feature)
        assertTrue(feature!!.hasVolume)
        assertTrue(feature.hasMute)

        val stream = d.playbackStreams.single()
        assertEquals(1, stream.terminalLink)
        assertEquals(0x01, stream.endpointAddress)
        assertEquals(192, stream.maxPacketSize)
        assertEquals(1, stream.formatTag)
        val format = stream.formats.single()
        assertEquals(2, format.channels)
        assertEquals(3, format.subslotSize)
        assertEquals(24, format.bitResolution)
        assertEquals(listOf(44100, 48000, 96000), format.sampleRates)
        assertEquals(listOf(44100, 48000, 96000), d.sampleRates)
        assertEquals(24, d.maxBitResolution)
        assertTrue(d.captureStreams.isEmpty())
        assertTrue(d.hasVolumeControl)
    }

    @Test fun exactRateOnlyNeverResamples() {
        val d = UsbAudioDescriptorParser.parse(uac1Dac)
        assertEquals(true, d.supportsRate(96000))
        assertEquals(true, d.supportsRate(44100))
        // A rate the DAC does not advertise must refuse playback, not resample.
        assertEquals(false, d.supportsRate(88200))
        assertEquals(false, d.supportsRate(192000))
    }

    /** UAC2 DAC: rates live behind clock-source queries, channels in AS General. */
    private val uac2Dac = bytes(
        intArrayOf(0x09, 0x04, 0x00, 0x00, 0x00, 0x01, 0x01, 0x00, 0x00),
        intArrayOf(0x09, 0x24, 0x01, 0x00, 0x02, 0x01, 0x0A, 0x00, 0x00), // AC header, bcdADC 2.00
        intArrayOf(0x11, 0x24, 0x02, 0x01, 0x01, 0x01, 0x00, 0x03, 0x02, 0x03, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00), // input terminal
        intArrayOf(0x0C, 0x24, 0x03, 0x02, 0x03, 0x01, 0x00, 0x01, 0x03, 0x00, 0x00, 0x00), // output terminal
        intArrayOf(0x08, 0x24, 0x0A, 0x03, 0x01, 0x07, 0x00, 0x00), // clock source 3
        intArrayOf(0x09, 0x04, 0x01, 0x01, 0x01, 0x01, 0x02, 0x00, 0x00),
        intArrayOf(0x10, 0x24, 0x01, 0x01, 0x00, 0x01, 0x01, 0x00, 0x00, 0x00, 0x02, 0x03, 0x00, 0x00, 0x00, 0x00), // AS general
        intArrayOf(0x06, 0x24, 0x02, 0x01, 0x04, 0x18), // format I: 4-byte slots, 24-bit
        intArrayOf(0x09, 0x05, 0x01, 0x01, 0x00, 0x04, 0x00, 0x00, 0x00), // iso OUT endpoint
    )

    @Test fun parsesUac2AndDefersRatesToClockQuery() {
        val d = UsbAudioDescriptorParser.parse(uac2Dac)
        assertTrue(d.isUac2)
        assertEquals(listOf(3), d.control?.clockSources)
        val format = d.playbackStreams.single().formats.single()
        assertEquals(2, format.channels)
        assertEquals(4, format.subslotSize)
        assertEquals(24, format.bitResolution)
        // AS General links terminal 1, whose bCSourceID is the clock source.
        assertEquals(3, format.clockSourceId)
        assertTrue(d.sampleRates.isEmpty())
        assertTrue(d.sampleRatesRequireQuery)
        // Unknown is not permission to guess (or resample).
        assertNull(d.supportsRate(48000))
    }

    /** UAC3 stereo PCM32 DAC with a cluster reference and a 44.1–768 kHz range. */
    private val uac3Dac = bytes(
        intArrayOf(0x09, 0x04, 0x00, 0x00, 0x00, 0x01, 0x01, 0x30, 0x00),
        intArrayOf(0x09, 0x24, 0x01, 0x00, 0x03, 0x01, 0x0A, 0x00, 0x00),
        intArrayOf(0x08, 0x26, 0x01, 0x00, 0x09, 0x00, 0x02, 0x00), // stereo cluster 9
        intArrayOf(0x0B, 0x24, 0x0B, 0x03, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00), // clock source 3
        intArrayOf(0x0B, 0x24, 0x07, 0x04, 0x01, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00), // master volume
        intArrayOf(0x09, 0x04, 0x01, 0x01, 0x01, 0x01, 0x02, 0x30, 0x00),
        intArrayOf(0x17, 0x24, 0x01, 0x01, 0x01, 0x00, 0x00, 0x00, 0x09, 0x00,
            0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x04, 0x20, 0x00, 0x00, 0x00),
        intArrayOf(0x0B, 0x24, 0x02, 0x44, 0xAC, 0x00, 0x00, 0x00, 0xB8, 0x0B, 0x00), // 44100..768000
        intArrayOf(0x09, 0x05, 0x01, 0x01, 0x00, 0x20, 0x01, 0x00, 0x00),
    )

    @Test fun parsesUac3PcmClusterFrequencyRangeAndVolume() {
        val d = UsbAudioDescriptorParser.parse(uac3Dac)
        assertTrue(d.isUac3)
        assertEquals(0x0300, d.control?.version)
        assertEquals(listOf(3), d.control?.clockSources)
        assertTrue(d.hasVolumeControl)
        val format = d.playbackStreams.single().formats.single()
        assertEquals(2, format.channels)
        assertEquals(4, format.subslotSize)
        assertEquals(32, format.bitResolution)
        assertEquals(listOf(44100..768000), format.sampleRateRanges)
        assertTrue(format.accepts(768000))
        assertFalse(format.accepts(800000))
        assertFalse(d.sampleRatesRequireQuery)
    }

    /** UAC1 continuous-range format: tSamFreq[0]=8000 at [8..10], [1]=192000 at [11..13]. */
    private val uac1Continuous = bytes(
        intArrayOf(0x09, 0x04, 0x01, 0x01, 0x01, 0x01, 0x02, 0x00, 0x00),
        intArrayOf(0x07, 0x24, 0x01, 0x01, 0x01, 0x01, 0x00),
        intArrayOf(0x0E, 0x24, 0x02, 0x01, 0x02, 0x03, 0x18, 0x00,
            0x40, 0x1F, 0x00, 0x00, 0xEE, 0x02),
        intArrayOf(0x09, 0x05, 0x01, 0x01, 0xC0, 0x00, 0x01, 0x00, 0x00),
    )

    @Test fun parsesContinuousSampleRateRange() {
        val d = UsbAudioDescriptorParser.parse(uac1Continuous)
        val format = d.playbackStreams.single().formats.single()
        assertTrue(format.continuous)
        assertEquals(8000, format.minRate)
        assertEquals(192000, format.maxRate)
        assertTrue(format.accepts(44100))
        assertTrue(format.accepts(192000))
        assertFalse(format.accepts(7999))
        assertEquals(true, d.supportsRate(96000))
        assertEquals(false, d.supportsRate(384000))
    }

    /** Same DAC as [uac1Dac] plus a feedback IN endpoint after the data endpoint. */
    private val uac1WithFeedback = bytes(
        intArrayOf(0x09, 0x04, 0x00, 0x00, 0x00, 0x01, 0x01, 0x00, 0x00),
        intArrayOf(0x09, 0x24, 0x01, 0x00, 0x01, 0x0A, 0x00, 0x01, 0x01),
        intArrayOf(0x09, 0x04, 0x01, 0x01, 0x01, 0x01, 0x02, 0x00, 0x00),
        intArrayOf(0x07, 0x24, 0x01, 0x01, 0x01, 0x01, 0x00),
        intArrayOf(0x11, 0x24, 0x02, 0x01, 0x02, 0x03, 0x18, 0x03,
            0x44, 0xAC, 0x00, 0x80, 0xBB, 0x00, 0x00, 0x77, 0x01),
        intArrayOf(0x09, 0x05, 0x01, 0x01, 0xC0, 0x00, 0x01, 0x00, 0x00), // data OUT
        intArrayOf(0x09, 0x05, 0x81, 0x15, 0x09, 0x00, 0x04, 0x00, 0x00), // feedback IN (sync+usage)
    )

    @Test fun feedbackEndpointDoesNotReplaceDataEndpoint() {
        val d = UsbAudioDescriptorParser.parse(uac1WithFeedback)
        assertEquals(1, d.playbackStreams.size)
        val stream = d.playbackStreams.single()
        assertEquals(0x01, stream.endpointAddress)
        // The extra IN endpoint is kept as feedback, not mistaken for capture.
        assertEquals(0x81, stream.feedbackEndpointAddress)
        assertEquals(9, stream.feedbackMaxPacketSize)
        assertEquals(4, stream.feedbackInterval)
        assertTrue(d.captureStreams.isEmpty())
    }

    @Test fun noFeedbackEndpointMeansZeroFeedbackFields() {
        val stream = UsbAudioDescriptorParser.parse(uac1Dac).playbackStreams.single()
        assertEquals(0, stream.feedbackEndpointAddress)
        assertEquals(0, stream.feedbackMaxPacketSize)
    }

    @Test fun uacLabelIsUnknownUntilDescriptorsAreRead() {
        fun info(descriptors: UsbAudioDescriptorSet) = UsbAudioDeviceInfo(
            deviceId = 1, vendorId = 1, productId = 1, manufacturer = null,
            product = null, serial = null, hasPermission = false, descriptors = descriptors)
        assertEquals("UAC", info(UsbAudioDescriptorSet()).uacLabel)
        assertEquals("UAC1", info(UsbAudioDescriptorParser.parse(uac1Dac)).uacLabel)
        assertEquals("UAC2", info(UsbAudioDescriptorParser.parse(uac2Dac)).uacLabel)
        assertEquals("UAC3", info(UsbAudioDescriptorParser.parse(uac3Dac)).uacLabel)
    }

    @Test fun truncatedOrNonAudioDescriptorsAreHarmless() {
        assertFalse(UsbAudioDescriptorParser.parse(ByteArray(0)).isAudioDevice)
        assertFalse(UsbAudioDescriptorParser.parse(byteArrayOf(9, 0x24)).isAudioDevice)
        val truncated = uac1Dac.copyOfRange(0, uac1Dac.size - 3)
        assertEquals(1, UsbAudioDescriptorParser.parse(truncated).streams.size)
        // A HID interface must not be mistaken for audio.
        val hid = bytes(intArrayOf(0x09, 0x04, 0x00, 0x00, 0x01, 0x03, 0x01, 0x00, 0x00))
        assertFalse(UsbAudioDescriptorParser.parse(hid).isAudioDevice)
    }
}
