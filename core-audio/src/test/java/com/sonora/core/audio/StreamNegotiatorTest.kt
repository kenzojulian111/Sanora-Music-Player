package com.sonora.core.audio

import com.sonora.audio.*
import org.junit.Assert.*
import org.junit.Test

class StreamNegotiatorTest {
    private val profile=HardwareProfile(1,HardwareDeviceClass.USB_DAC,"USB",listOf(44100,48000,88200,96000),listOf(21,22))
    @Test fun lockAndPeak() {
        val tags=mapOf("REPLAYGAIN_TRACK_GAIN" to listOf("+6 dB"),"REPLAYGAIN_TRACK_PEAK" to listOf("1.25"))
        val usb=DeviceSettings("usb",true,ReplayGainMode.Track)
        assertEquals(1.0,usb.gain(tags),0.0)
        assertEquals(0.8,usb.copy(locked=false).gain(tags),0.00001)
    }
    @Test fun classifyAndPrioritize() {
        fun d(type:Int,rates:List<Int> = emptyList())=RouteDevice(type,type,"",rates,listOf(2),listOf(2))
        val devices=listOf(d(2),d(8),d(4),d(22))
        assertEquals(HardwareDeviceClass.entries.reversed(),devices.map(HardwareAudioProfiler::classify))
        assertEquals(HardwareDeviceClass.STANDARD_INTERNAL,HardwareAudioProfiler.classify(d(3,listOf(48000))))
        assertEquals(d(22),HardwareAudioProfiler.select(devices,null))
        assertEquals(d(8),HardwareAudioProfiler.select(devices,8))
    }
    @Test fun exactFormatsAndFamilyFallback() {
        for(rate in listOf(44100,48000,88200,96000,176400,192000)) for(bits in listOf(16,24,32)) {
            val plans=StreamNegotiator.plans(SourceStreamInfo(rate,bits,2),profile,OutputBackend.Auto,36)
            if (profile.supportedSampleRates.contains(rate)) {
                assertEquals(rate,plans.first().rate)
                assertEquals(mapOf(16 to 2,24 to 21,32 to 22)[bits],plans.first().encoding)
                assertEquals(rate,plans.first {it.backend==OutputBackend.AAudio}.rate)
            } else {
                if (rate > 96000) {
                    assertEquals(4, plans.first().tier)
                    assertEquals(rate / 2, plans.first().rate)
                } else {
                    assertEquals(5, plans.first().tier)
                    assertEquals(48000, plans.first().rate)
                }
            }
            assertTrue(plans.any {it.encoding==4})
            if(rate>96000) assertEquals(rate/2,plans.first {it.tier==4}.rate)
            if(rate>96000) assertTrue(plans.any {it.tier==4 && it.backend==OutputBackend.AAudio && it.rate==rate/2})
            if(rate!=48000) assertEquals(5,plans.last().tier)
        }
    }
    @Test fun manuallySelectedOboeKeepsAPlatformRateFallback() {
        val plans=StreamNegotiator.plans(SourceStreamInfo(96000,24,2),profile.copy(supportedSampleRates=listOf(48000)),OutputBackend.AAudio,36)
        assertTrue(plans.all {it.backend==OutputBackend.AAudio})
        assertTrue(plans.any {it.tier==5 && it.rate==48000})
        assertEquals(5, plans.first().tier)
        assertEquals(48000, plans.first().rate)
        assertFalse(plans.any {it.rate==96000})
    }
    @Test fun bitPerfectRequiresApiAndChannelMask() {
        val p=profile.copy(bitPerfectModes=listOf(MixerMode(96000,21,4),MixerMode(96000,22,12)))
        val s=SourceStreamInfo(96000,24,2)
        val plans=StreamNegotiator.plans(s,p,OutputBackend.Auto,34)
        assertEquals(StreamPlan(1,OutputBackend.DirectPcm,96000,22,true),plans.first())
        assertFalse(StreamNegotiator.plans(s,p,OutputBackend.Auto,33).any {it.perfect})
        assertFalse(StreamNegotiator.plans(s,p,OutputBackend.AAudio,36).any {it.backend!=OutputBackend.AAudio})
        assertEquals(14400000L,SourceStreamInfo(192000,32,2,2764800000L).durationMs)
    }
    @Test fun directProfileCanExposeRateHiddenFromDeviceInfo() {
        val p=profile.copy(supportedSampleRates=listOf(48000),directModes=listOf(MixerMode(96000,21,12)))
        val plans=StreamNegotiator.plans(SourceStreamInfo(96000,24,2),p,OutputBackend.Auto,33,lock=false)
        assertEquals(96000,plans.first().rate)
        assertTrue(plans.any {it.backend==OutputBackend.DirectPcm && it.rate==96000})
        assertEquals(HardwareDeviceClass.HI_RES_WIRED_OR_DAP,HardwareAudioProfiler.classify(RouteDevice(3,3,"headset",listOf(48000),listOf(2),listOf(2)),p.directModes))
    }
}
