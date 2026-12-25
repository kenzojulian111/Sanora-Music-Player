package com.sonora.core.audio.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbRatePlanTest {
    private val d = UsbAudioDescriptorParser.parse(ab13xDescriptors())
    private val device = UsbAudioDeviceInfo(7, 0x001F, 0x0B21, null, null, null, true, d, UsbSpeed.FULL)
    private val out = d.playbackStreams.single()
    private val pcm = out.formats.single()

    // All expanded capabilities below are synthetic. The physical fixture only advertises 48 kHz.
    private fun synthetic(vararg streams: UsbAudioStream): UsbAudioDeviceInfo {
        val alts = streams.map { UsbInterfaceDescriptor(it.interfaceNumber, it.altSetting, 1, 2, 0) }
        return device.copy(descriptors = d.copy(streams = streams.toList(), interfaces = (d.interfaces + alts).distinct()))
    }

    private fun rates(vararg hz: Int) = out.copy(formats = listOf(pcm.copy(sampleRates = hz.toList())))
    private val dual = synthetic(rates(44_100, 48_000))

    @Test fun ab13xOnlySupports48kAndNoPhysicalSwitchIsPossible() {
        assertEquals("AB13X hanya mendukung 48000 Hz", UsbRatePlan.sweepMessage(device))
        assertTrue(UsbRatePlan.supports(device, 48_000))
        val port = FakePort()
        for (rate in listOf(44_100, 88_200, 96_000, 176_400, 192_000)) {
            assertFalse(UsbRatePlan.supports(device, rate))
            assertNull(UsbRatePlan.choose(device, rate))
            assertThrows(IllegalArgumentException::class.java) { UsbRatePlan.switch(device, 48_000, rate, port) }
        }
        assertThrows(IllegalArgumentException::class.java) { UsbRatePlan.switch(device, 48_000, 48_000, port) }
        assertTrue(port.events.isEmpty())
    }

    @Test fun exactChoiceRemainsBoundToItsOwnAlternateSetting() {
        val alt2 = rates(88_200, 96_000, 176_400, 192_000).copy(altSetting = 2, maxPacketSize = 768)
        val info = synthetic(rates(44_100, 48_000), alt2)
        for (rate in listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000)) {
            val choice = requireNotNull(UsbRatePlan.choose(info, rate))
            assertEquals(rate, choice.rateHz)
            assertTrue(choice.format.accepts(rate))
            assertEquals(if (rate > 48_000) 2 else 1, choice.stream.altSetting)
        }
        assertNull(UsbRatePlan.choose(synthetic(rates(44_100)), 96_000))
        assertNull(UsbRatePlan.choose(device, 0))
        assertFalse(UsbRatePlan.sweepMessage(info).contains("hanya"))
    }

    @Test fun precisionSelectionNeverTradesTheSourceClockForAnAlternateFormat() {
        val packed = out.copy(altSetting = 2, formats = listOf(pcm.copy(subslotSize = 3, bitResolution = 24)))
        val info = synthetic(out, packed)
        assertEquals(2, UsbRatePlan.choose(info, 48_000, 24)?.stream?.altSetting)
        assertEquals(1, UsbRatePlan.choose(info, 48_000, 16)?.stream?.altSetting)
        assertNull(UsbRatePlan.choose(info, 44_100, 24))
        assertNull(UsbRatePlan.choose(info, 96_000, 16))
    }

    @Test fun continuousRangesAreBoundedAndTheLargestPacketMustFit() {
        val range = pcm.copy(sampleRates = emptyList(), minRate = 44_100, maxRate = 48_000)
        val continuous = synthetic(out.copy(formats = listOf(range)))
        assertTrue(UsbRatePlan.supports(continuous, 47_999))
        assertFalse(UsbRatePlan.supports(continuous, 48_001))
        // 44.1 kHz needs the 45th frame every tenth packet. A 44-frame endpoint is insufficient.
        fun full(capacity: Int) = synthetic(rates(44_100).copy(maxPacketSize = capacity))
        assertFalse(UsbRatePlan.supports(full(176), 44_100))
        assertTrue(UsbRatePlan.supports(full(180), 44_100))
        assertFalse(UsbRatePlan.supports(full(0x880), 44_100))
        val high = synthetic(rates(96_000).copy(maxPacketSize = 48)).copy(speed = UsbSpeed.HIGH)
        assertTrue(UsbRatePlan.supports(high, 96_000))
        assertFalse(UsbRatePlan.supports(high.copy(speed = UsbSpeed.FULL), 96_000))
    }

    @Test fun missingPermissionUnsupportedClockOrUnsafeEndpointCannotAuthorizeARate() {
        val ac = requireNotNull(d.control)
        val invalid = listOf(
            device.copy(hasPermission = false), device.copy(speed = UsbSpeed.UNKNOWN), device.copy(productId = 2),
            dual.copy(descriptors = d.copy(control = ac.copy(version = 0x0200, bcdADC = 0x0200))),
            synthetic(out.copy(endpointAddress = 0x83)), synthetic(out.copy(formatTag = 3)),
            synthetic(out.copy(classEndpoint = null)), synthetic(out.copy(feedbackEndpointAddress = 0x81)),
            synthetic(out.copy(synchronization = 1)), synthetic(out.copy(terminalLink = 4)),
            synthetic(out.copy(formats = listOf(pcm.copy(channels = 1)))),
        )
        for (info in invalid) assertNull(UsbRatePlan.choose(info, 48_000))
    }

    private class FakePort(private val onStep: (String) -> Unit = {}) : UsbRateSwitchPort {
        val events = mutableListOf<String>()
        var gone = false
        var wrongReadback = false
        private var hz = 0
        private fun event(step: String) {
            events += step
            onStep(step)
        }
        override fun detached() = gone
        override fun fadeOutAndDrain() = event("fade out + drain")
        override fun selectAlt(alt: Int) = event("alt $alt")
        override fun setRate(endpoint: Int, payload: ByteArray): Int {
            assertEquals(0x03, endpoint)
            assertEquals(3, payload.size)
            hz = payload.foldRight(0) { b, acc -> (acc shl 8) or (b.toInt() and 0xff) }
            event("SET $hz")
            return payload.size
        }
        override fun read(request: UsbControlRead): ByteArray {
            assertEquals(UsbControlRead(0xA2, 0x81, 0x0100, 3, 3), request)
            event("GET $hz")
            return if (wrongReadback) byteArrayOf(0, 0, 0) else ByteArray(3) { (hz ushr (8 * it)).toByte() }
        }
        override fun fadeIn(choice: UsbRateChoice) = event("fade in ${choice.rateHz}")
        override fun cancelAndDrain() = event("cancel + drain")
    }

    @Test fun thirtySyntheticSwitchesResetTheSameAltAndVerifyEachRequestedRate() {
        val port = FakePort()
        var rate = 48_000
        repeat(30) {
            val next = if (rate == 48_000) 44_100 else 48_000
            UsbRatePlan.switch(dual, rate, next, port)
            assertEquals(listOf("fade out + drain", "alt 0", "SET $next", "GET $next", "alt 1",
                "GET $next", "fade in $next"), port.events)
            port.events.clear()
            rate = next
        }
    }

    @Test fun controlOrAlternateFailureDrainsAndReturnsToIdleWithoutResumingAudio() {
        val info = synthetic(out, rates(96_000).copy(altSetting = 2))
        for (step in listOf("fade out + drain", "SET 96000", "GET 96000", "alt 2")) {
            val port = FakePort { if (it == step) error("Stall") }
            assertThrows(IllegalStateException::class.java) { UsbRatePlan.switch(info, 48_000, 96_000, port) }
            assertEquals(listOf(step, "cancel + drain", "alt 0"), port.events.takeLast(3))
        }
        val wrong = FakePort().apply { wrongReadback = true }
        assertThrows(IllegalStateException::class.java) { UsbRatePlan.switch(info, 48_000, 96_000, wrong) }
        assertEquals(listOf("GET 96000", "cancel + drain", "alt 0"), wrong.events.takeLast(3))
    }

    @Test fun detachDuringSwitchCancelsWithoutFurtherUsbControls() {
        lateinit var port: FakePort
        port = FakePort { if (it == "SET 44100") port.gone = true }
        assertThrows(IllegalStateException::class.java) { UsbRatePlan.switch(dual, 48_000, 44_100, port) }
        assertEquals(listOf("fade out + drain", "alt 0", "SET 44100", "cancel + drain"), port.events)
    }
}
