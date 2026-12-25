package com.sonora.core.audio.usb

import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbToneSetupTest {
    private val descriptors = UsbAudioDescriptorParser.parse(ab13xDescriptors())
    private val device = UsbAudioDeviceInfo(
        deviceId = 7, vendorId = 0x001F, productId = 0x0B21,
        manufacturer = null, product = null, serial = null, hasPermission = true,
        descriptors = descriptors, speed = UsbSpeed.FULL,
    )
    private val rate = byteArrayOf(0x80.toByte(), 0xBB.toByte(), 0)
    private val getRate = UsbControlRead(0xA2, 0x81, 0x0100, 0x0003, 3)
    private val getMute = UsbControlRead(0xA1, 0x81, 0x0100, 0x0200, 1)
    private val getVolume = UsbControlRead(0xA1, 0x81, 0x0200, 0x0200, 2)

    @Test fun onlyVerifiedFullSpeedDeviceWithPermissionIsEligible() {
        val target = UsbToneSetup.validate(device)
        assertEquals(1, target.stream.interfaceNumber)
        assertEquals(1, target.stream.altSetting)
        assertEquals(0, target.control)
        assertEquals(2, target.feature?.id)
        assertTrue(target.readEndpoint)
        for (speed in UsbSpeed.values().filter { it != UsbSpeed.FULL }) {
            assertThrows(IllegalArgumentException::class.java) { UsbToneSetup.validate(device.copy(speed = speed)) }
        }
        val wrongId = descriptors.copy(device = descriptors.device!!.copy(productId = 1))
        for (invalid in listOf(device.copy(hasPermission = false), device.copy(productId = 1),
            device.copy(vendorId = 1), device.copy(descriptors = wrongId))) {
            assertThrows(IllegalArgumentException::class.java) { UsbToneSetup.validate(invalid) }
        }
    }

    @Test fun rejectUnverifiedAlternateFormatRateEndpointOrTopologyBeforeClaim() {
        fun reject(d: UsbAudioDescriptorSet) {
            assertThrows(IllegalArgumentException::class.java) { UsbToneSetup.validate(device.copy(descriptors = d)) }
        }
        val out = descriptors.playbackStreams.single()
        for (stream in listOf(
            out.copy(altSetting = 2), out.copy(endpointAddress = 4), out.copy(synchronization = 1),
            out.copy(feedbackEndpointAddress = 0x81), out.copy(interval = 2), out.copy(maxPacketSize = 128),
            out.copy(classEndpoint = null), out.copy(formats = listOf(UsbAudioFormat(2, 3, 24, listOf(48_000)))),
            out.copy(formats = listOf(out.formats.single().copy(sampleRates = listOf(44_100)))),
        )) reject(descriptors.copy(streams = listOf(stream)))
        reject(descriptors.copy(interfaces = descriptors.interfaces.filterNot { it.number == 1 && it.alternateSetting == 0 }))
        val ac = descriptors.control!!
        reject(descriptors.copy(control = ac.copy(interfaceNumber = 1)))
        reject(descriptors.copy(control = ac.copy(featureUnits = listOf(UsbAudioFeatureUnit(2, 1, listOf(0, 3, 3))))))
        reject(descriptors.copy(control = ac.copy(terminals = ac.terminals.filterNot { it.id == 3 })))
    }

    @Test fun writesExactRateOnceThenVerifiesRateAndReadsOnlyMasterCurrentValues() {
        val operations = mutableListOf<Any>()
        val report = StringBuilder()
        UsbToneSetup.configure(read = { request ->
            operations += request
            when (request) {
                getRate -> rate
                getMute -> byteArrayOf(1)
                getVolume -> byteArrayOf(0x80.toByte(), 0xF3.toByte())
                else -> error("Unexpected $request")
            }
        }, writeRate = { request ->
            operations += request
            assertEquals(0x22, request.type)
            assertEquals(0x01, request.request)
            assertEquals(0x0100, request.value)
            assertEquals(0x0003, request.index)
            assertArrayEquals(rate, request.payload)
            request.payload.fill(0)
            assertArrayEquals(rate, request.payload)
            3
        }, report = report)
        assertEquals(listOf(UsbRateWrite(), getRate, getMute, getVolume), operations)
        assertTrue(report.contains("GET_CUR = 48000 Hz [80 BB 00]"))
        assertTrue(report.contains("Mute GET_CUR = true [01]"))
        assertTrue(report.contains("Volume GET_CUR = -12.5 dB (raw=-3200) [80 F3]"))
        assertThrows(IllegalArgumentException::class.java) { UsbRateWrite(44_100) }
    }

    @Test fun shortOrFailedSetNeverContinuesEvenIfEndpointWasAlreadyAt48k() {
        for (written in listOf(-1, 0, 1, 2)) {
            val report = StringBuilder()
            assertThrows(IllegalStateException::class.java) {
                UsbToneSetup.configure({ throw AssertionError("Unexpected read") }, { written }, report)
            }
            assertTrue(report.contains("EP 0x03 SET_CUR"))
            assertTrue(report.contains("$written/3 bytes"))
        }
    }

    @Test fun malformedOrWrongReadbackStopsBeforeAnyFeatureQuery() {
        for (bytes in listOf(byteArrayOf(0x44, 0xAC.toByte(), 0), byteArrayOf(0, 0, 0), byteArrayOf(0))) {
            val report = StringBuilder()
            assertThrows(IllegalStateException::class.java) {
                UsbToneSetup.configure({ assertEquals(getRate, it); bytes }, { 3 }, report)
            }
            assertTrue(report.contains("EP 0x03 SET_CUR"))
            assertTrue(report.contains("EP 0x03 GET_CUR failed"))
        }
    }

    @Test fun missingOrBoostedHardwareVolumeFailsWithPartialReadings() {
        for (bytes in listOf(byteArrayOf(), byteArrayOf(0, 1))) {
            val report = StringBuilder()
            assertThrows(IllegalStateException::class.java) {
                UsbToneSetup.configure({ request -> when (request) {
                    getRate -> rate
                    getMute -> byteArrayOf(0)
                    getVolume -> bytes
                    else -> error("Unexpected $request")
                } }, { 3 }, report)
            }
            assertTrue(report.contains("48000 Hz [80 BB 00]"))
            assertTrue(report.contains("Mute GET_CUR = false [00]"))
            assertTrue(report.contains("FU 2 master GET_CUR failed"))
        }
    }

    @Test fun cancellationPropagatesWithoutMoreControlRequests() {
        assertThrows(CancellationException::class.java) {
            UsbToneSetup.configure({ throw AssertionError("Unexpected read") }, { throw CancellationException() }, StringBuilder())
        }
    }
}
