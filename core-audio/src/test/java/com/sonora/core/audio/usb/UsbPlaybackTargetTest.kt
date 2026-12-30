package com.sonora.core.audio.usb

import android.media.AudioFormat
import org.junit.Assert.*
import org.junit.Test

class UsbPlaybackTargetTest {
    private fun stream(rate: Int, channels: Int = 2, subslot: Int = 3, bits: Int = 24, endpoint: Int = 0x01) =
        UsbAudioStream(1, 1, endpoint, 192, 1, 0, 0,
            listOf(UsbAudioFormat(channels, subslot, bits, sampleRates = listOf(rate))), 1)

    private fun device(
        streams: List<UsbAudioStream>,
        permission: Boolean = true,
        version: Int = 0x0100,
        clocks: List<Int> = emptyList(),
    ) = UsbAudioDeviceInfo(
        deviceId = 1, vendorId = 0x1234, productId = 0x5678,
        manufacturer = "Test", product = "DAC", serial = null,
        hasPermission = permission,
        descriptors = UsbAudioDescriptorSet(UsbAudioControl(version, 0, emptyList(), emptyList(), clocks), streams),
    )

    @Test fun picksExactRateStreamAndSubslotEncoding() {
        val target = selectUsbPlaybackTarget(listOf(device(listOf(stream(96000)))), 96000, 2, 24)
        assertNotNull(target)
        assertEquals(AudioFormat.ENCODING_PCM_24BIT_PACKED, target!!.encoding)
        assertEquals(0x01, target.stream.endpointAddress)
        val wide = selectUsbPlaybackTarget(listOf(device(listOf(stream(96000, subslot = 4, bits = 32)))), 96000, 2, 24)
        assertEquals(AudioFormat.ENCODING_PCM_32BIT, wide?.encoding)
        val narrow = selectUsbPlaybackTarget(listOf(device(listOf(stream(48000, subslot = 2, bits = 16)))), 48000, 2, 16)
        assertEquals(AudioFormat.ENCODING_PCM_16BIT, narrow?.encoding)
    }

    @Test fun neverPicksARateTheDacDidNotAdvertise() {
        // 88200 is not advertised by this DAC: refuse instead of resampling.
        assertNull(selectUsbPlaybackTarget(listOf(device(listOf(stream(96000)))), 88200, 2, 24))
        // Channel mismatch is refused too.
        assertNull(selectUsbPlaybackTarget(listOf(device(listOf(stream(96000, channels = 1)))), 96000, 2, 24))
    }

    @Test fun requiresUsbPermission() {
        assertNull(selectUsbPlaybackTarget(listOf(device(listOf(stream(96000)), permission = false)), 96000, 2, 24))
    }

    @Test fun uac2WithUnqueriedClockRatesIsAClockQueryCandidateNotAGuess() {
        // UAC2 rates live behind the clock source: the candidate is only
        // usable once UsbPcmAudioOutput SET_CURs the exact rate and reads
        // it back. Selection alone never claims the rate is advertised.
        val uac2 = device(listOf(stream(0).copy(formats = listOf(UsbAudioFormat(2, 4, 24)))),
            version = 0x0200, clocks = listOf(3))
        val target = selectUsbPlaybackTarget(listOf(uac2), 96000, 2, 24)
        assertNotNull(target)
        assertTrue(target!!.needsClockQuery)
        assertEquals(3, target.clockSourceId)
    }

    @Test fun exactRateCandidateBeatsClockQueryCandidate() {
        // A UAC2 query candidate (even 32-bit, listed first) must lose to
        // an exact-rate descriptor match on another device.
        val queryDevice = device(
            listOf(stream(0).copy(formats = listOf(UsbAudioFormat(2, 4, 32)))),
            version = 0x0200, clocks = listOf(3),
        )
        val exactDevice = device(listOf(stream(48000)))
        val target = selectUsbPlaybackTarget(listOf(queryDevice, exactDevice), 48000, 2, 24)
        assertNotNull(target)
        assertFalse(target!!.needsClockQuery)
        assertEquals(AudioFormat.ENCODING_PCM_24BIT_PACKED, target.encoding)
    }

    @Test fun captureEndpointsAreNotPlayback() {
        val micOnly = device(listOf(stream(96000, endpoint = 0x81)))
        assertNull(selectUsbPlaybackTarget(listOf(micOnly), 96000, 2, 24))
    }

    @Test fun rejectsNarrowValidBitsEvenInsideAWideContainer() {
        val pcm16 = device(listOf(stream(96000, subslot = 2, bits = 16)))
        assertNull(selectUsbPlaybackTarget(listOf(pcm16), 96000, 2, 24))
        assertNotNull(selectUsbPlaybackTarget(listOf(pcm16), 96000, 2, 16))
        val padded16 = device(listOf(stream(96000, subslot = 4, bits = 16)))
        assertNull(selectUsbPlaybackTarget(listOf(padded16), 96000, 2, 24))
        val padded24 = device(listOf(stream(96000, subslot = 4, bits = 24)))
        assertNotNull(selectUsbPlaybackTarget(listOf(padded24), 96000, 2, 24))
        assertNull(selectUsbPlaybackTarget(listOf(padded24), 96000, 2, 32))
    }

    @Test fun clockQueryCannotBypassSourcePrecisionRequirement() {
        val uac2 = device(listOf(stream(0).copy(formats = listOf(UsbAudioFormat(2, 4, 16)))),
            version = 0x0200, clocks = listOf(3))
        assertNull(selectUsbPlaybackTarget(listOf(uac2), 96000, 2, 24))
    }
}
