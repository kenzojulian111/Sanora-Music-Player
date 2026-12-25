package com.sonora.core.audio.usb

import org.junit.Assert.*
import org.junit.Test

class UsbAudioDescriptorParserTest {
    private fun bytes(vararg parts: IntArray): ByteArray = parts.flatMap { it.toList() }.map { it.toByte() }.toByteArray()

    @Test fun physicalAb13xSeparatesPlaybackFromMicrophoneAndHid() {
        val raw = ab13xDescriptors()
        assertEquals(236, raw.size)
        val d = UsbAudioDescriptorParser.parse(raw)
        assertEquals(UsbDeviceDescriptor(0x0200, 64, 0x001f, 0x0b21, 1), d.device)
        assertEquals(UsbConfigurationDescriptor(1, 0x80, 50), d.configurations.single())
        val ac = requireNotNull(d.control)
        assertEquals(0x0100, ac.bcdADC)
        assertEquals(0, ac.protocol)
        assertEquals(0, ac.interfaceNumber)
        val out = d.playbackStreams.single()
        assertEquals(1, out.interfaceNumber)
        assertEquals(1, out.altSetting)
        assertEquals(0, out.protocol)
        assertEquals(1, out.formatTag)
        assertEquals(UsbAudioFormat(2, 2, 16, listOf(48000), formatType = 1), out.formats.single())
        assertEquals(false, d.supportsRate(96000))
        assertEquals(0x03, out.endpointAddress)
        assertEquals(2, out.synchronization) // Adaptive
        assertEquals(384, out.maxPacketSize)
        assertEquals(1, out.interval)
        assertEquals(UsbClassEndpoint(0x01, 1, 1), out.classEndpoint)
        assertEquals(0, out.feedbackEndpointAddress)

        assertEquals(1, out.terminalLink)
        assertEquals(0x0101, ac.terminals.single { it.id == out.terminalLink }.type)
        val master = ac.featureUnits.single { it.sourceId == out.terminalLink }
        assertEquals(2, master.id)
        assertEquals(listOf(3, 0, 0), master.rawControls)
        assertEquals(listOf(UsbAudioFeatureUnit.MUTE or UsbAudioFeatureUnit.VOLUME, 0, 0), master.controls)
        assertEquals(0x0301, ac.terminals.single { it.id == 3 && it.sourceId == master.id }.type)

        val mic = d.captureStreams.single()
        assertEquals(2, mic.interfaceNumber)
        assertEquals(0x83, mic.endpointAddress)
        assertEquals(UsbClassEndpoint(0x01, 0, 0), mic.classEndpoint)
        assertEquals(UsbAudioFormat(1, 2, 16, listOf(48000), formatType = 1), mic.formats.single())
        assertEquals(5, ac.terminals.single { it.id == mic.terminalLink }.sourceId)
        assertEquals(UsbInterfaceDescriptor(3, 0, 3, 0, 0), d.interfaces.single { it.number == 3 })
        assertEquals(listOf(0, 1), d.interfaces.filter { it.number == 1 }.map { it.alternateSetting })
        assertFalse(d.streams.any { it.interfaceNumber == 3 })
    }

    @Test fun repeatedAcAndMultipleConfigurationsAreVisibleToClaimValidation() {
        val raw = ab13xDescriptors()
        val d = UsbAudioDescriptorParser.parse(raw + raw.copyOfRange(18, raw.size))
        assertEquals(2, d.configurations.size)
        assertEquals(-1, d.control?.interfaceNumber)
        assertEquals(2, d.interfaces.count { it.interfaceClass == 1 && it.subclass == 1 })
    }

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
        intArrayOf(0x0A, 0x24, 0x01, 0x03, 0x21, 0x00, 0x00, 0x00, 0x00, 0x00), // category 3, length 33
        intArrayOf(0x08, 0x26, 0x01, 0x00, 0x09, 0x00, 0x02, 0x00), // stereo cluster 9
        intArrayOf(0x0C, 0x24, 0x0B, 0x03, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00), // clock source 3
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

    @Test fun csEndpointFieldsFollowDataEndpointAndVersionSpecificOffsets() {
        val data = uac1WithFeedback.copyOf(uac1WithFeedback.size - 9)
        val feedback = uac1WithFeedback.takeLast(9).toByteArray()
        fun playback(raw: ByteArray) = UsbAudioDescriptorParser.parse(raw).playbackStreams.single().classEndpoint
        val cs = byteArrayOf(7, 0x25, 1, 1, 2, 0x34, 0x12)
        assertEquals(UsbClassEndpoint(1, 2, 0x1234), playback(data + cs + feedback + byteArrayOf(7, 0x25, 1, 0, 0, 0, 0)))
        assertNull(playback(data + feedback + cs))
        assertNull(playback(data + byteArrayOf(6, 0x25, 1, 1, 1, 1)))
        assertNull(playback(data + byteArrayOf(7, 0x25, 2, 1, 1, 1, 1)))
        assertNull(playback(uac2Dac + cs))
        assertEquals(UsbClassEndpoint(0x80, 1, 0x1234), playback(uac2Dac +
            byteArrayOf(8, 0x25, 1, 0x80.toByte(), 0x0c, 1, 0x34, 0x12)))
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

    @Test fun rejectsMalformedLengthsAndToleratesEveryTruncatedPrefix() {
        for (raw in listOf(uac1Dac, uac1Continuous, uac1WithFeedback, uac2Dac, uac3Dac, ab13xDescriptors())) {
            for (size in 0..raw.size) UsbAudioDescriptorParser.parse(raw.copyOf(size))
        }
        for (badLength in listOf(0, 1, 255)) {
            val raw = byteArrayOf(badLength.toByte()) + uac1Dac
            assertFalse(UsbAudioDescriptorParser.parse(raw).isAudioDevice)
        }
    }

    @Test fun uac1FeatureUnitRequiresWholeControlsAndExcludesStringIndex() {
        val header = uac1Dac.copyOf(18)
        fun parse(vararg fields: Int) = UsbAudioDescriptorParser.parse(
            header + bytes(intArrayOf(5 + fields.size, 0x24, 6, 3, 2, *fields))
        ).control!!.featureUnits

        assertTrue(parse().isEmpty()) // exactly 5 bytes, no bControlSize
        assertTrue(parse(0, 3, 0).isEmpty())
        assertTrue(parse(5, 3, 0).isEmpty())
        assertTrue(parse(1, 3).isEmpty()) // no complete control plus iFeature
        assertTrue(parse(2, 3, 0, 2, 0).isEmpty()) // incomplete channel
        val master = parse(1, 0, 3).single()
        assertEquals(listOf(0), master.controls)
        assertFalse(master.hasVolume || master.hasMute)
        assertEquals(listOf(3, 0x102), parse(2, 3, 0, 2, 1, 7).single().controls)
    }

    @Test fun zeroProtocolUsesAudioContextAndAdvertisedRatesOnly() {
        // Synthetic USB Audio descriptors. No product name, VID/PID or assumed device rates.
        fun alt(number: Int, slot: Int, rate: Int) = bytes(
            intArrayOf(9, 4, 1, number, 1, 1, 2, 0, 0),
            intArrayOf(7, 0x24, 1, 1, 0, 1, 0),
            intArrayOf(11, 0x24, 2, 1, 2, slot, slot * 8, 1, rate, rate ushr 8, rate ushr 16),
            intArrayOf(9, 5, 1, 9, 0x40, 2, 1, 0, 0),
        )
        val raw = alt(1, 2, 48000) + alt(2, 3, 96000)
        val d = UsbAudioDescriptorParser.parse(raw)
        assertEquals(0x0100, d.control?.version)
        assertNull(d.control?.bcdADC)
        assertEquals(listOf(1, 2), d.playbackStreams.map { it.altSetting })
        assertTrue(d.playbackStreams.all { it.protocol == 0 })
        val (pcm16, pcm24) = d.playbackStreams.map { it.formats.single() }
        assertEquals(UsbAudioFormat(2, 2, 16, listOf(48000), formatType = 1), pcm16)
        assertEquals(UsbAudioFormat(2, 3, 24, listOf(96000), formatType = 1), pcm24)
        assertEquals(false, d.supportsRate(44100))
        assertNull(UsbAudioDescriptorParser.parse(raw.copyOf(9)).control) // interface alone is ambiguous
        val midi = byteArrayOf(9, 4, 0, 0, 0, 1, 3, 0, 0)
        assertFalse(UsbAudioDescriptorParser.parse(midi).isAudioDevice)
        assertTrue(UsbAudioDescriptorParser.parse(uac2Dac).isUac2) // zero protocol, valid UAC2 header
    }

    @Test fun incompleteUac1RateListsAndInvalidSlotWidthsCannotAdvertisePcm() {
        val format = uac1Continuous.copyOf()
        format[16 + 7] = 3 // only two frequencies fit in the descriptor
        assertTrue(UsbAudioDescriptorParser.parse(format).playbackStreams.isEmpty())
        format[16 + 7] = 0
        format[16 + 6] = 32 // 32 bits in a 3-byte slot
        assertTrue(UsbAudioDescriptorParser.parse(format).playbackStreams.isEmpty())
    }

    @Test fun uac2ClockAndFeedbackBelongToThePlaybackAlt() {
        val raw = uac2Dac.copyOf(uac2Dac.size - 9).apply {
            this[7] = 0x20
            val streaming = size - 6 - 16 - 9
            this[streaming + 4] = 2
            this[streaming + 7] = 0x20
        } + byteArrayOf(7, 5, 1, 5, 0, 4, 1, 7, 5, 0x82.toByte(), 0x11, 4, 0, 4)
        val d = UsbAudioDescriptorParser.parse(raw)
        assertEquals(0x0200, d.control?.bcdADC)
        assertEquals(0x20, d.control?.protocol)
        assertEquals(listOf(3), d.control?.clockSources)
        assertTrue(d.sampleRatesRequireQuery)
        val stream = d.playbackStreams.single()
        assertEquals(0x20, stream.protocol)
        assertEquals(1, stream.synchronization)
        assertEquals(0x82, stream.feedbackEndpointAddress)
        assertEquals(4, stream.feedbackMaxPacketSize)
        assertEquals(4, stream.feedbackInterval)
        assertEquals(UsbAudioFormat(2, 4, 24, clockSourceId = 3, formatType = 1), stream.formats.single())
    }

    @Test fun shortUac2ControlDescriptorsDoNotAdvertiseClocksTerminalsOrChannelMasks() {
        val raw = uac2Dac.copyOf(18) + bytes(
            intArrayOf(4, 0x24, 10, 3),
            intArrayOf(9, 0x24, 2, 1, 1, 1, 0, 3, 2),
            intArrayOf(6, 0x24, 3, 2, 3, 1),
            intArrayOf(9, 0x24, 6, 3, 2, 15, 0, 0, 0),
        )
        val control = UsbAudioDescriptorParser.parse(raw).control!!
        assertTrue(control.clockSources.isEmpty())
        assertTrue(control.terminals.isEmpty())
        assertTrue(control.featureUnits.isEmpty())
    }

    @Test fun dataInIsNotExplicitFeedbackWithoutUsageOrSynchAddress() {
        val raw = uac1WithFeedback.copyOf().apply { this[size - 9 + 3] = 1 }
        fun playback() = UsbAudioDescriptorParser.parse(raw).playbackStreams.single()
        assertEquals(0, playback().feedbackEndpointAddress)
        raw[raw.size - 18 + 8] = 0x81.toByte() // OUT bSynchAddress points to the IN endpoint
        assertEquals(0x81, playback().feedbackEndpointAddress)
    }

    @Test fun uac3CategoryAndLengthCannotOverwriteVersionBeforeStreaming() {
        // No following AS descriptor can restore the version and mask a bad AC header read.
        val controlOnly = uac3Dac.copyOf(9 + 10 + 8 + 12 + 11)
        val control = UsbAudioDescriptorParser.parse(controlOnly).control!!
        assertEquals(0x0300, control.version)
        assertEquals(0x30, control.protocol)
        assertNull(control.bcdADC)
        assertEquals(3, control.category)
        assertEquals(listOf(3), control.clockSources)
        assertEquals(listOf(4), control.featureUnits.single().rawControls)
        assertTrue(control.featureUnits.single().hasVolume)
        val truncatedClock = uac3Dac.copyOf(9 + 10 + 8 + 11).apply { this[9 + 10 + 8] = 11 }
        assertTrue(UsbAudioDescriptorParser.parse(truncatedClock).control!!.clockSources.isEmpty())
    }
}
