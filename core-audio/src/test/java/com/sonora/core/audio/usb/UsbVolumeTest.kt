package com.sonora.core.audio.usb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbVolumeTest {
    @Test fun uac1MasterControlsUseInterfaceRecipientEntityAndSignedLittleEndian() {
        val controls = UsbVolumeControls(0, 2)
        assertEquals(UsbControlRead(0xA1, 0x81, 0x0100, 0x0200, 1), controls.mute)
        assertEquals(UsbControlRead(0xA1, 0x81, 0x0200, 0x0200, 2), controls.volume)
        assertEquals(controls.volume.copy(request = 0x82), controls.minimum)
        assertEquals(controls.volume.copy(request = 0x83), controls.maximum)
        assertEquals(controls.volume.copy(request = 0x84), controls.resolution)
        val set = controls.setVolume(-35 * 256)
        assertEquals(0x21, set.type)
        assertEquals(0x01, set.request)
        assertEquals(0x0200, set.index)
        assertEquals(0x0200, set.value)
        assertEquals(controls.volume, set.readback)
        assertArrayEquals(byteArrayOf(0, 0xDD.toByte()), set.payload)
        assertArrayEquals(byteArrayOf(0, 0xD3.toByte()), controls.setVolume(-45 * 256).payload)
        assertArrayEquals(byteArrayOf(-1, -1), controls.setVolume(-1).payload)
        assertArrayEquals(byteArrayOf(1), controls.setMute(true).payload)
        assertArrayEquals(byteArrayOf(0), controls.setMute(false).payload)
        assertEquals(controls.mute, controls.setMute(true).readback)
        assertEquals(0x0703, UsbVolumeControls(3, 7).setVolume(-256).index)
        assertThrows(IllegalArgumentException::class.java) { controls.setVolume(1) }
        assertThrows(IllegalArgumentException::class.java) { controls.setVolume(-32768) }
        assertThrows(IllegalArgumentException::class.java) { UsbVolumeControls(0, 0) }
    }

    @Test fun resolutionIsRelativeToMinimumWithTiesRoundedQuieterAndNoClipping() {
        val limits = UsbVolumeRange(-45 * 256, 0, 2 * 256)
        assertTrue(limits.valid)
        assertEquals(-45 * 256, limits.hardwareFor(-60))
        assertEquals(-35 * 256, limits.hardwareFor(-34))
        assertEquals(-33 * 256, limits.hardwareFor(-33))
        assertEquals(-1 * 256, limits.hardwareFor(0))
        val coarse = UsbVolumeRange(-80 * 256, 0, 80 * 256)
        assertEquals(-80 * 256, coarse.hardwareFor(-35))
        assertEquals(0, coarse.hardwareFor(0))
        val start = UsbVolumeRange(-50 * 256, 0, 20 * 256)
        assertEquals(-50 * 256, start.safeStart())
        for (invalid in listOf(UsbVolumeRange(-1, 0, 0), UsbVolumeRange(0, 0, 1),
            UsbVolumeRange(-1, -2, 1), UsbVolumeRange(-32768, 0, 1))) {
            assertFalse(invalid.valid)
            assertThrows(IllegalArgumentException::class.java) { invalid.hardwareFor(-35) }
        }
        for (res in listOf(1, 32, 100, 255, 256, 512, 600, 1000)) {
            val range = UsbVolumeRange(-11520, 0, res)
            for (db in -60..-1) {
                val raw = range.hardwareFor(db)
                assertTrue(raw in range.min..-1)
                assertEquals(0, (raw - range.min) % res)
                assertTrue(range.softwareFor(db) in -15..0)
            }
        }
    }

    @Test fun stepsSpanMinusSixtyToUnityAndStartAtMinusThirtyFive() {
        assertEquals(-35, UsbVolumeState.dbForStep(UsbVolumeState.START_STEP))
        assertEquals(-60, UsbVolumeState.dbForStep(1))
        assertEquals(0, UsbVolumeState.dbForStep(UsbVolumeState.MAX_STEP))
        assertEquals(0, UsbVolumeState.dbForStep(Int.MAX_VALUE))
        assertEquals(-60, UsbVolumeState.dbForStep(Int.MIN_VALUE))
        for (step in 1..UsbVolumeState.MAX_STEP) {
            val db = UsbVolumeState.dbForStep(step)
            assertEquals(step, UsbVolumeState.nearestStep(db.toDouble()))
            if (step > 1) assertTrue(db - UsbVolumeState.dbForStep(step - 1) in 1..2)
        }
    }
}
