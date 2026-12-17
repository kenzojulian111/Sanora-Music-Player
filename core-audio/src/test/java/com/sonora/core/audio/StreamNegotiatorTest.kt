package com.sonora.core.audio

import android.media.AudioDeviceInfo.*
import com.sonora.audio.*
import org.junit.Assert.*
import org.junit.Test

class StreamNegotiatorTest {
    private val profile = HardwareProfile(1, HardwareDeviceClass.USB_DAC, "USB audio · Model",
        listOf(44100, 48000, 88200, 96000), listOf(21, 22), deviceType = TYPE_USB_DEVICE, productName = "Model")
    private val source = SourceStreamInfo(96000, 24, 2)
    private fun device(type: Int) = RouteDevice(type, type, "", emptyList(), listOf(2), listOf(2))

    @Test fun lockAndPeak() {
        val tags=mapOf("REPLAYGAIN_TRACK_GAIN" to listOf("+6 dB"),"REPLAYGAIN_TRACK_PEAK" to listOf("1.25"))
        val usb=DeviceSettings("usb",true,ReplayGainMode.Track)
        assertEquals(1.0,usb.gain(tags),0.0)
        assertEquals(0.8,usb.copy(locked=false).gain(tags),0.00001)
    }

    @Test fun classifyAudioSinksWithoutInferringDacFromJackOrProductName() {
        val jack = device(TYPE_WIRED_HEADPHONES)
        val headset = device(TYPE_WIRED_HEADSET).copy(sampleRates = listOf(48000))
        val hiRes = jack.copy(sampleRates = listOf(96000))
        val peripheral = device(TYPE_UNKNOWN).copy(name = "USB DAC")
        val input = device(TYPE_USB_DEVICE).copy(isSink = false, isSource = true)
        assertEquals(HardwareDeviceClass.UNKNOWN, HardwareAudioProfiler.classify(peripheral))
        assertEquals(HardwareDeviceClass.UNKNOWN, HardwareAudioProfiler.classify(input))
        assertEquals(HardwareDeviceClass.STANDARD_INTERNAL, HardwareAudioProfiler.classify(device(TYPE_BUILTIN_SPEAKER)))
        assertEquals(HardwareDeviceClass.WIRELESS_OR_DIGITAL, HardwareAudioProfiler.classify(device(TYPE_BLUETOOTH_A2DP)))
        assertEquals(HardwareDeviceClass.USB_DAC, HardwareAudioProfiler.classify(device(TYPE_USB_HEADSET)))
        assertEquals(HardwareDeviceClass.WIRED_ANALOG, HardwareAudioProfiler.classify(jack))
        assertEquals(HardwareDeviceClass.WIRED_ANALOG, HardwareAudioProfiler.classify(headset))
        assertEquals(HardwareDeviceClass.HI_RES_WIRED_OR_DAP, HardwareAudioProfiler.classify(hiRes))
        assertEquals("Wired Headphones", HardwareAudioProfiler.name(hiRes))
        assertEquals("USB audio", HardwareAudioProfiler.name(device(TYPE_USB_DEVICE)))
    }

    @Test fun routedDeviceTakesPrecedenceAndAStaleIdCannotSelectAnotherDevice() {
        val input = device(TYPE_USB_DEVICE).copy(isSink = false, isSource = true)
        val phone = device(TYPE_BUILTIN_SPEAKER)
        val wired = device(TYPE_WIRED_HEADPHONES)
        val usb = device(TYPE_USB_HEADSET)
        val devices = listOf(input, phone, wired, usb)
        assertEquals(usb, HardwareAudioProfiler.select(devices, null))
        assertEquals(phone, HardwareAudioProfiler.select(devices, null, phone.id))
        assertEquals(wired, HardwareAudioProfiler.select(devices, wired.id, phone.id))
        assertEquals(usb, HardwareAudioProfiler.select(devices, input.id))
        assertEquals(usb, HardwareAudioProfiler.select(devices, 999))
        assertEquals(phone, HardwareAudioProfiler.select(devices, 999, phone.id))
        assertNull(HardwareAudioProfiler.select(listOf(input), null))
    }

    @Test fun displayNameChangesRetainPreviouslySavedPreferences() {
        val usbKey = "USB_DAC/USB DAC · Model"
        assertEquals(usbKey, profile.settingsKey { it == usbKey })
        assertEquals("USB_DAC/USB audio · Model", profile.settingsKey { false })
        val jack = profile.copy(deviceType = TYPE_WIRED_HEADPHONES, deviceClass = HardwareDeviceClass.WIRED_ANALOG,
            displayName = "Wired Headphones", supportedSampleRates = emptyList())
        val highKey = "HI_RES_WIRED_OR_DAP/Wired Headphones (Hi-Res DAC)"
        assertEquals(highKey, jack.settingsKey { it == highKey })
        val standardKey = "STANDARD_INTERNAL/Wired Headset"
        assertEquals(standardKey, jack.copy(supportedSampleRates = listOf(48000)).settingsKey { it == standardKey })
    }

    @Test fun unavailableEmptyUnsupportedAndFailedMixerProbesFallBackToRegularPcm() {
        val defaults = MixerMode(96000, 21, 12)
        val cases = listOf(
            MixerStatus.API_UNAVAILABLE to HardwareAudioProfiler.discoverMixer(profile) { null },
            MixerStatus.EMPTY to HardwareAudioProfiler.discoverMixer(profile) { emptyList() },
            MixerStatus.UNSUPPORTED to HardwareAudioProfiler.discoverMixer(profile) { listOf(defaults to false) },
            MixerStatus.PERMISSION_DENIED to HardwareAudioProfiler.discoverMixer(profile) { throw SecurityException() },
            MixerStatus.FAILED to HardwareAudioProfiler.discoverMixer(profile.copy(bitPerfectModes = listOf(defaults))) { throw IllegalStateException() },
        )
        for ((status, p) in cases) {
            assertEquals(status, p.mixerStatus)
            val plans = StreamNegotiator.plans(source, p, OutputBackend.Auto, 34)
            assertEquals(StreamPlan(2, OutputBackend.DirectPcm, 96000, 21), plans.first())
            assertFalse(plans.any { it.perfect })
        }
    }

    @Test fun mixerSelectionRequiresExactIntegerFormatMaskBackendAndLock() {
        val stereo = MixerMode(96000, 22, 12)
        val p = HardwareAudioProfiler.discoverMixer(profile) {
            listOf(MixerMode(96000, 21, 4) to true, MixerMode(96000, 21, 12) to false,
                MixerMode(96000, 2, 12) to true, stereo to true)
        }
        assertEquals(MixerStatus.AVAILABLE, p.mixerStatus)
        assertEquals(4, p.mixerModes.size)
        assertEquals(setOf(CapabilitySource.AUDIO_DEVICE_INFO, CapabilitySource.MIXER_ATTRIBUTES), p.provenance)
        assertEquals(StreamPlan(1, OutputBackend.DirectPcm, 96000, 22, true),
            StreamNegotiator.plans(source, p, OutputBackend.Auto, 34).single { it.perfect })
        assertFalse(StreamNegotiator.plans(source, p, OutputBackend.Auto, 33).any { it.perfect })
        assertFalse(StreamNegotiator.plans(source, p, OutputBackend.Auto, 34, lock = false).any { it.perfect })
        assertFalse(StreamNegotiator.plans(source, p, OutputBackend.AAudio, 34).any { it.perfect })
        assertFalse(StreamNegotiator.plans(source, p.copy(deviceClass = HardwareDeviceClass.WIRED_ANALOG), OutputBackend.Auto, 34).any { it.perfect })
    }

    @Test fun pureFlacRejectsLossyFallbackEvenWhenOnlyLowerRatesAreAdvertised() {
        val p = profile.copy(supportedSampleRates = listOf(48000), nativeMixerRateHz = 48000,
            bitPerfectModes = listOf(MixerMode(48000, 21, 12)))
        for ((bits, formats) in mapOf(16 to listOf(2, 21, 22), 24 to listOf(21, 22), 32 to listOf(22))) {
            val plans = StreamNegotiator.plans(source.copy(bitsPerSample = bits), p, OutputBackend.Auto, 34)
            assertEquals(formats, plans.map { it.encoding }.distinct())
            assertTrue(plans.all { it.rate == source.sampleRate })
        }
        // API < 31 has no PCM24/32 encodings; float carries the 24-bit
        // source exactly, so plans must fall back to FLOAT instead of
        // being empty (which broke playback on Android 8-11).
        val legacy = StreamNegotiator.plans(source, p, OutputBackend.Auto, 30)
        assertTrue(legacy.all { it.rate == source.sampleRate })
        assertEquals(listOf(4), legacy.map { it.encoding }.distinct())
    }

    @Test fun sourceRateOnlyEvenAcrossClockFamilies() {
        val p = profile.copy(supportedSampleRates = listOf(48000, -1, 88200, 0, 96000, 96000, 192000), nativeMixerRateHz = 44100)
        val plans = StreamNegotiator.plans(SourceStreamInfo(176400, 24, 2), p, OutputBackend.Auto, 36, lock = false)
        assertEquals(listOf(176400), plans.map { it.rate }.distinct())
        assertEquals(listOf(21, 22, 4, 2), plans.takeWhile { it.rate == 176400 }.map { it.encoding }.distinct())
        assertEquals(plans.distinct(), plans)
        assertEquals(14400000L, SourceStreamInfo(192000, 32, 2, 2764800000L).durationMs)
    }

    @Test fun missingRateListsAndHigherPrimaryRatesNeverAddAnUpsample() {
        val p = profile.copy(supportedSampleRates = emptyList())
        assertEquals(setOf(CapabilitySource.AUDIO_DEVICE_INFO), p.provenance)
        assertTrue(StreamNegotiator.plans(source, p, OutputBackend.Auto, 36).all { it.rate == 96000 })
        val low = SourceStreamInfo(44100, 16, 2)
        val primary = profile.copy(nativeMixerRateHz = 48000)
        val plans = StreamNegotiator.plans(low, primary, OutputBackend.AAudio, 36)
        assertTrue(plans.all { it.rate == 44100 && it.backend == OutputBackend.AAudio })
        assertEquals(2, plans.first().encoding)
        val fallback = StreamNegotiator.plans(source, p.copy(nativeMixerRateHz = 48000), OutputBackend.AAudio, 36, lock = false)
        assertEquals(listOf(96000), fallback.map { it.rate }.distinct())
        assertTrue(fallback.all { it.backend == OutputBackend.AAudio })
    }

    @Test fun wiredAutoPrioritizesOnlyLosslessDirectProfilesForTheActiveMediaRoute() {
        val p = profile.copy(deviceClass = HardwareDeviceClass.WIRED_ANALOG, mediaPolicyMatch = true,
            directModes = listOf(MixerMode(96000, 22, 12), MixerMode(96000, 21, 4), MixerMode(48000, 21, 12)))
        fun auto(device: HardwareProfile, api: Int = 34) = StreamNegotiator.plans(source, device, OutputBackend.Auto, api)
        val plans = auto(p)
        assertEquals(StreamPlan(2, OutputBackend.DirectPcm, 96000, 22), plans.first())
        assertEquals(plans.distinct(), plans)
        assertEquals(OutputBackend.AAudio, plans[1].backend)
        assertEquals(OutputBackend.AAudio, auto(p.copy(mediaPolicyMatch = false)).first().backend)
        assertEquals(OutputBackend.AAudio, auto(p, 32).first().backend)
        assertTrue(StreamNegotiator.plans(source, p, OutputBackend.AAudio, 34).all { it.backend == OutputBackend.AAudio })
    }

    @Test fun internalAndWiredAutoPreferOboeWithoutLosingPrecision() {
        for (type in listOf(HardwareDeviceClass.WIRED_ANALOG, HardwareDeviceClass.HI_RES_WIRED_OR_DAP, HardwareDeviceClass.STANDARD_INTERNAL)) {
            val p = profile.copy(deviceClass = type)
            for ((bits, first) in mapOf(16 to 2, 24 to 21, 32 to 22)) {
                val plans = StreamNegotiator.plans(source.copy(bitsPerSample = bits), p, OutputBackend.Auto, 36)
                assertEquals(StreamPlan(2, OutputBackend.AAudio, 96000, first), plans.first())
            }
            val legacy = StreamNegotiator.plans(source, p, OutputBackend.DirectPcm, 30, lock = false)
            assertEquals(listOf(4, 2), legacy.map { it.encoding }.distinct())
            assertTrue(legacy.all { it.backend == OutputBackend.DirectPcm })
        }
    }

    @Test fun everyPlanStaysAtSourceRateAcrossBackendsApisLocksAndProfiles() {
        val profiles = listOf(
            profile,
            profile.copy(supportedSampleRates = listOf(48000), deviceClass = HardwareDeviceClass.STANDARD_INTERNAL),
            profile.copy(supportedSampleRates = emptyList(), deviceClass = HardwareDeviceClass.WIRED_ANALOG),
            profile.copy(supportedSampleRates = listOf(44100, 192000), deviceClass = HardwareDeviceClass.HI_RES_WIRED_OR_DAP),
            profile.copy(deviceClass = HardwareDeviceClass.WIRELESS_OR_DIGITAL),
        )
        for (p in profiles) for (api in listOf(26, 30, 31, 33, 34, 36))
            for (backend in OutputBackend.entries) for (lock in listOf(true, false))
                for (bits in listOf(16, 24, 32)) {
                    val plans = StreamNegotiator.plans(
                        source.copy(bitsPerSample = bits), p, backend, api, lock)
                    assertTrue("plans must exist", plans.isNotEmpty())
                    assertTrue(
                        "converted plan leaked: api=$api backend=$backend lock=$lock bits=$bits $plans",
                        plans.all { it.rate == source.sampleRate })
                }
    }

    @Test fun noRateCandidatesBesidesSourceAtAnyApi() {
        val p = profile.copy(supportedSampleRates = listOf(48000),
            directModes = listOf(MixerMode(88200, 21, 12), MixerMode(64000, 21, 4), MixerMode(80000, 6, 12)),
            mixerModes = listOf(MixerMode(32000, 22, 12)))
        fun rates(api: Int) = StreamNegotiator.plans(source, p, OutputBackend.Auto, api, lock = false).map { it.rate }.distinct()
        assertEquals(listOf(96000), rates(32))
        assertEquals(listOf(96000), rates(33))
        assertEquals(listOf(96000), rates(34))
    }
}
