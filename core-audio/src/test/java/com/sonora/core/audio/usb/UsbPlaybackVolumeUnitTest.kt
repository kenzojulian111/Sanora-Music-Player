package com.sonora.core.audio.usb

import org.junit.Assert.*
import org.junit.Test

class UsbPlaybackVolumeUnitTest {
    private val playback = UsbAudioStream(1, 1, 1, 192, 1, 0, 0, emptyList(), 1, terminalLink = 7)
    private fun descriptors(vararg units: UsbAudioFeatureUnit) =
        UsbAudioDescriptorSet(UsbAudioControl(0x0100, 0, emptyList(), units.toList()), listOf(playback))
    private fun unit(id: Int, source: Int) = UsbAudioFeatureUnit(id, source, listOf(UsbAudioFeatureUnit.VOLUME))

    @Test fun captureFeatureUnitCannotBeSelectedForPlaybackVolume() {
        val capture = unit(3, 2)
        val output = unit(9, 7)
        assertEquals(output, descriptors(capture, output).playbackVolumeUnit(playback))
        assertNull(descriptors(capture).playbackVolumeUnit(playback))
        assertNull(descriptors(output).playbackVolumeUnit(playback.copy(endpointAddress = 0x81)))
    }

    @Test fun ambiguousOrMissingLinkMeansFixedHardwareVolume() {
        assertNull(descriptors(unit(9, 7), unit(10, 7)).playbackVolumeUnit(playback))
        assertNull(descriptors(unit(9, 7)).playbackVolumeUnit(playback.copy(terminalLink = 0)))
        assertNull(descriptors(unit(9, 10), unit(10, 9)).playbackVolumeUnit(playback))
    }
}
