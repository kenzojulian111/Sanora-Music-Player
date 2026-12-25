package com.sonora.core.audio.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbControlQueriesTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private val master = UsbAudioFeatureUnit(2, 1, listOf(3, 0, 0))

    @Test fun ab13xUsesPlaybackEndpointAndMasterChannelZeroOnly() {
        // The addresses come from the device dump. The device's actual gain is still unknown.
        val requests = mutableListOf<UsbControlRead>()
        val rate = UsbControlQueries.uac1Rate(3) {
            requests += it
            bytes(0x80, 0xBB, 0x00)
        }
        val feature = UsbControlQueries.uac1Feature(0, master) {
            requests += it
            when {
                it.value == 0x0100 -> bytes(1)
                it.request == 0x81 -> bytes(0x80, 0xF3)
                it.request == 0x82 -> bytes(0, 0xC0)
                it.request == 0x83 -> bytes(0, 6)
                it.request == 0x84 -> bytes(0x80, 0)
                else -> error("Unexpected $it")
            }
        }
        assertEquals(listOf(
            UsbControlRead(0xA2, 0x81, 0x0100, 0x0003, 3),
            UsbControlRead(0xA1, 0x81, 0x0100, 0x0200, 1),
            UsbControlRead(0xA1, 0x81, 0x0200, 0x0200, 2),
            UsbControlRead(0xA1, 0x82, 0x0200, 0x0200, 2),
            UsbControlRead(0xA1, 0x83, 0x0200, 0x0200, 2),
            UsbControlRead(0xA1, 0x84, 0x0200, 0x0200, 2),
        ), requests)
        assertTrue(rate.contains("48000 Hz [80 BB 00]"))
        assertTrue(feature.contains("Mute GET_CUR = true"))
        assertTrue(feature.contains("GET_CUR = -12.5 dB (raw=-3200) [80 F3]"))
        assertTrue(feature.contains("GET_MIN = -64.0 dB"))
        assertTrue(feature.contains("GET_MAX = 6.0 dB"))
        assertTrue(feature.contains("GET_RES = 0.5 dB"))
    }

    @Test fun uac1ReadsAllThreeFrequencyBytesAndSkipsUnadvertisedControls() {
        assertTrue(UsbControlQueries.uac1Rate(7) { bytes(0, 0xEE, 2) }.contains("192000 Hz"))
        UsbControlQueries.uac1Feature(4, master.copy(controls = listOf(0, 3, 3))) {
            error("Channel controls must never be queried")
        }
        val mute = UsbControlQueries.uac1Feature(4, master.copy(controls = listOf(1, 2))) {
            assertEquals(UsbControlRead(0xA1, 0x81, 0x0100, 0x0204, 1), it)
            bytes(0)
        }
        assertTrue(mute.contains("Mute GET_CUR = false"))
    }

    @Test fun uac1DistinguishesSilenceFromFiniteSignedGain() {
        val text = UsbControlQueries.uac1Feature(0, master.copy(controls = listOf(2))) {
            when (it.request) {
                0x81 -> bytes(0, 0x80)
                0x82 -> bytes(0, 0xC0)
                0x83 -> bytes(0, 0)
                0x84 -> bytes(1, 0)
                else -> error("Unexpected $it")
            }
        }
        assertTrue(text.contains("−∞ dB (raw=-32768)"))
        assertTrue(text.contains("0.00390625 dB"))
    }

    @Test fun uac1RejectsInvalidResponsesAndShortReads() {
        for (data in listOf(bytes(), bytes(0x80, 0xBB), bytes(0, 0, 0), bytes(0x80, 0xBB, 0, 0))) {
            assertThrows(IllegalStateException::class.java) { UsbControlQueries.uac1Rate(3) { data } }
        }
        for (mute in listOf(bytes(), bytes(2), bytes(0, 0))) {
            assertThrows(IllegalStateException::class.java) { UsbControlQueries.uac1Feature(0, master) { mute } }
        }
        for (volume in listOf(bytes(0), bytes(0, 0))) {
            assertThrows(IllegalStateException::class.java) {
                UsbControlQueries.uac1Feature(0, master) { if (it.length == 1) bytes(0) else volume }
            }
        }
    }

    @Test fun uac2UsesEntityInIndexHighByteAndTwoPassRange() {
        val requests = mutableListOf<UsbControlRead>()
        val report = UsbControlQueries.uac2Clock(5, 0xA9) {
            requests += it
            when (it.length) {
                4 -> bytes(0, 0x77, 1, 0)
                2 -> bytes(2, 0)
                26 -> bytes(
                    2, 0,
                    0x44, 0xAC, 0, 0, 0x44, 0xAC, 0, 0, 0, 0, 0, 0,
                    0x80, 0xBB, 0, 0, 0, 0xEE, 2, 0, 0x80, 0xBB, 0, 0,
                )
                else -> error("Unexpected $it")
            }
        }
        assertEquals(listOf(
            UsbControlRead(0xA1, 0x01, 0x0100, 0xA905, 4),
            UsbControlRead(0xA1, 0x02, 0x0100, 0xA905, 2),
            UsbControlRead(0xA1, 0x02, 0x0100, 0xA905, 26),
        ), requests)
        assertTrue(report.contains("CUR = 96000 Hz"))
        assertTrue(report.contains("44100..44100 Hz · RES = 0 Hz"))
        assertTrue(report.contains("48000..192000 Hz · RES = 48000 Hz"))
    }

    @Test fun uac2RejectsMalformedOrOversizedRanges() {
        for (header in listOf(bytes(1), bytes(0, 0), bytes(65, 0), bytes(0xff, 0xff))) {
            assertThrows(IllegalStateException::class.java) {
                UsbControlQueries.uac2Clock(0, 3) {
                    assertTrue(it.length <= 4)
                    if (it.request == 1) bytes(0x80, 0xBB, 0, 0) else header
                }
            }
        }
        for (body in listOf(ByteArray(13), ByteArray(14), bytes(1, 0, 0, 0x77, 1, 0, 0x80, 0xBB, 0, 0, 1, 0, 0, 0))) {
            assertThrows(IllegalStateException::class.java) {
                UsbControlQueries.uac2Clock(0, 3) {
                    when (it.length) {
                        4 -> bytes(0x80, 0xBB, 0, 0)
                        2 -> bytes(1, 0)
                        else -> body
                    }
                }
            }
        }
    }

    @Test fun refusesWritesCaptureAndInvalidEntityAddressesBeforeTransfer() {
        for (type in listOf(0x21, 0x22)) {
            assertThrows(IllegalArgumentException::class.java) { UsbControlRead(type, 1, 0x0100, 3, 3) }
        }
        for (endpoint in listOf(0, 0x10, 0x83)) {
            assertThrows(IllegalArgumentException::class.java) { UsbControlQueries.uac1Current(endpoint) }
        }
        for ((iface, id) in listOf(-1 to 1, 256 to 1, 0 to 0, 0 to 256)) {
            assertThrows(IllegalArgumentException::class.java) { UsbControlQueries.uac2Current(iface, id) }
        }
    }
}
