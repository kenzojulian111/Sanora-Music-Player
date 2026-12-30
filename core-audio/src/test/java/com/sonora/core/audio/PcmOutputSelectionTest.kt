package com.sonora.core.audio

import com.sonora.audio.HardwareDeviceClass
import com.sonora.audio.HardwareProfile
import com.sonora.core.audio.usb.*
import org.junit.Assert.*
import org.junit.Test

class PcmOutputSelectionTest {
    private val profile = HardwareProfile(1, HardwareDeviceClass.USB_DAC, "DAC", listOf(96000), listOf(21))
    private fun device(bits: Int = 24, rate: Int = 96000) = UsbAudioDeviceInfo(
        8, 1, 2, "Test", "DAC", null, true, UsbAudioDescriptorSet(
            UsbAudioControl(0x0100, 0, emptyList(), emptyList()), listOf(
                UsbAudioStream(1, 1, 1, 1023, 1, 0, 0,
                    listOf(UsbAudioFormat(2, 3, bits, listOf(rate))), 1),
            ),
        ),
    )

    @Test fun autoPrefersConcreteUsbEvenWhenAndroidProfileIsOnlySpeaker() {
        val plans = pcmOutputPlans(SourceStreamInfo(96000, 24, 2),
            profile.copy(deviceClass = HardwareDeviceClass.STANDARD_INTERNAL), OutputBackend.Auto, 26,
            locked = true, mixerFree = false, devices = listOf(device()))
        assertEquals(OutputBackend.DirectPcm, plans.first().backend)
        assertNotNull(plans.first().usbTarget)
        assertEquals(21, plans.first().encoding)
        assertTrue(plans.all { it.rate == 96000 })
    }

    @Test fun explicitAAudioDoesNotAcquireRawUsb() {
        val plans = pcmOutputPlans(SourceStreamInfo(96000, 24, 2), profile, OutputBackend.AAudio, 34,
            locked = true, mixerFree = false, devices = listOf(device()))
        assertTrue(plans.all { it.usbTarget == null && it.backend == OutputBackend.AAudio })
    }

    @Test fun strictUsbIsAcceptedWithoutAndroidBitPerfectMixerAttributes() {
        val plans = pcmOutputPlans(SourceStreamInfo(96000, 24, 2), profile, OutputBackend.Auto, 26,
            locked = true, mixerFree = true, devices = listOf(device()))
        var opened = 0
        val selected = negotiateOutput(plans, 1, false, true, {}, 96000) { plan, _, _ ->
            opened++
            assertNotNull(plan.usbTarget)
            ClientStreamInfo(backend = "USB isochronous", sharingMode = "Exclusive (usbfs)")
        }
        assertNotNull(selected.usbTarget)
        assertEquals(1, opened)
    }

    @Test fun strictUnsupportedUsbRateOrPrecisionFailsExplicitly() {
        for (dac in listOf(device(rate = 48000), device(bits = 16))) {
            val error = assertThrows(OutputRejected::class.java) {
                pcmOutputPlans(SourceStreamInfo(96000, 24, 2), profile, OutputBackend.Auto, 34,
                    locked = true, mixerFree = true, devices = listOf(dac))
            }
            assertTrue(error.message!!.contains("96000 Hz / 24 valid bits"))
        }
    }

    @Test fun nonStrictUnsupportedUsbKeepsPlatformPlansWithoutPretendingRawSupport() {
        val plans = pcmOutputPlans(SourceStreamInfo(96000, 24, 2), profile, OutputBackend.Auto, 34,
            locked = true, mixerFree = false, devices = listOf(device(rate = 48000)))
        assertTrue(plans.isNotEmpty())
        assertTrue(plans.all { it.usbTarget == null && it.rate == 96000 })
        val reason = platformUsbFallbackReason(SourceStreamInfo(96000, 24, 2), plans.first(), listOf(device(rate = 48000)))
        assertTrue(reason!!.contains("instead of USB direct"))
        assertTrue(reason.contains("unverified"))
    }

    @Test fun strictFailedClockCannotEscapeToPlatformAAudio() {
        val plans = pcmOutputPlans(SourceStreamInfo(96000, 24, 2), profile, OutputBackend.Auto, 34,
            locked = true, mixerFree = true, devices = listOf(device()))
        var calls = 0
        val error = assertThrows(OutputRejected::class.java) {
            negotiateOutput(plans, 2, false, true, {}, 96000) { plan, _, _ ->
                calls++
                assertNotNull(plan.usbTarget)
                throw OutputRejected(OpenFailure.RATE_UNSUPPORTED, "DAC rejected original clock")
            }
        }
        assertEquals(1, calls)
        assertTrue(error.message!!.contains("original 96000 Hz"))
    }

    @Test fun rawUsbHasNoPlatformFallbackClaimAndSpeakerCandidateCannotHidePlatformFallback() {
        val source = SourceStreamInfo(96000, 24, 2)
        val dac = device()
        val plans = pcmOutputPlans(source, profile.copy(deviceClass = HardwareDeviceClass.STANDARD_INTERNAL),
            OutputBackend.Auto, 34, locked = true, mixerFree = false, devices = listOf(dac))
        assertNull(platformUsbFallbackReason(source, plans.first(), listOf(dac)))
        val platform = plans.first { it.usbTarget == null && it.backend == OutputBackend.AAudio }
        assertNotNull(platformUsbFallbackReason(source, platform, listOf(dac)))
        assertNull(platformUsbFallbackReason(source, platform, emptyList()))
    }
}
