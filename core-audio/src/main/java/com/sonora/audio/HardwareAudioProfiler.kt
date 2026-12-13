package com.sonora.audio

import android.media.*
import android.os.Build
import com.sonora.core.audio.RouteDevice

enum class HardwareDeviceClass { USB_DAC, HI_RES_WIRED_OR_DAP, WIRELESS_OR_DIGITAL, STANDARD_INTERNAL }
data class MixerMode(val rate:Int,val encoding:Int,val mask:Int)
data class HardwareProfile(val deviceId:Int, val deviceClass:HardwareDeviceClass, val displayName:String,
    val supportedSampleRates:List<Int>, val supportedEncodings:List<Int>, val nativeMixerRateHz:Int=48000,
    val framesPerBurst:Int=256,val bitPerfectModes:List<MixerMode> = emptyList(),
    val directModes:List<MixerMode> = emptyList()) {
    val supportsArbitraryHalRates get()=supportedSampleRates.isEmpty()
    fun supportsExactRate(rate:Int, encodings:Collection<Int>, mask:Int):Boolean =
        supportsArbitraryHalRates || supportedSampleRates.contains(rate) ||
            directModes.any {it.rate==rate && it.mask==mask && it.encoding in encodings} ||
            bitPerfectModes.any {it.rate==rate && it.mask==mask && it.encoding in encodings}
}

object HardwareAudioProfiler {
    fun classify(d:RouteDevice)=classify(d,emptyList())
    fun classify(d:RouteDevice, directModes:Collection<MixerMode>)=when(d.type) {
        AudioDeviceInfo.TYPE_USB_DEVICE,AudioDeviceInfo.TYPE_USB_HEADSET,AudioDeviceInfo.TYPE_USB_ACCESSORY -> HardwareDeviceClass.USB_DAC
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,AudioDeviceInfo.TYPE_WIRED_HEADSET,AudioDeviceInfo.TYPE_LINE_ANALOG,AudioDeviceInfo.TYPE_AUX_LINE ->
            if(d.sampleRates.isEmpty() || d.sampleRates.any {it>48000} || d.encodings.any {it==21 || it==22} ||
                directModes.any {it.rate>48000 || it.encoding==21 || it.encoding==22}) HardwareDeviceClass.HI_RES_WIRED_OR_DAP else HardwareDeviceClass.STANDARD_INTERNAL
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,AudioDeviceInfo.TYPE_BLE_HEADSET,AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_HDMI,AudioDeviceInfo.TYPE_HDMI_ARC,AudioDeviceInfo.TYPE_HDMI_EARC -> HardwareDeviceClass.WIRELESS_OR_DIGITAL
        else -> HardwareDeviceClass.STANDARD_INTERNAL
    }
    fun name(d:RouteDevice):String=name(d,classify(d))
    private fun name(d:RouteDevice,deviceClass:HardwareDeviceClass):String {
        val product=d.name.filterNot {it.isISOControl()}.trim().take(80)
        val label=when(d.type) {
            2 -> return "Phone Speaker"
            1 -> return "Earpiece"
            3,4,5,19 -> return if(deviceClass==HardwareDeviceClass.HI_RES_WIRED_OR_DAP) "Wired Headphones (Hi-Res DAC)" else "Wired Headset"
            11,12,22 -> "USB DAC"
            8,23,26,27 -> "Bluetooth"
            9,10,29 -> "HDMI"
            else -> return product.ifBlank {"Android output"}
        }
        return if(product.isBlank() || product.equals(label,true) || product.equals(Build.MODEL,true)) label else "$label · $product"
    }
    fun select(devices:List<RouteDevice>, routed:Int?)=devices.find {it.id==routed}
        ?: devices.minByOrNull { when(it.type) {11,12,22->0;3,4,5,19->1;8,23,26,27,9,10,29->2;2->3;else->4} }

    fun inspect(audio:AudioManager,routed:Int?=null):HardwareProfile {
        val outputs=audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val d=select(outputs.map {RouteDevice(it.id,it.type,it.productName.toString(),it.sampleRates.sorted(),it.encodings.sorted(),it.channelCounts.toList())},routed)
            ?: RouteDevice(0,0,"Android output",emptyList(),emptyList(),emptyList())
        val device=outputs.find { it.id==d.id }
        val modes=if(Build.VERSION.SDK_INT>=34 && device!=null) runCatching {
            audio.getSupportedMixerAttributes(device).filter {it.mixerBehavior==AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT}
                .map {MixerMode(it.format.sampleRate,it.format.encoding,it.format.channelMask)}
        }.getOrDefault(emptyList()) else emptyList()
        val attrs=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val directModes=if(Build.VERSION.SDK_INT>=33) runCatching {
            audio.getDirectProfilesForAttributes(attrs).orEmpty().asSequence()
                .filter {it.encapsulationType==AudioProfile.AUDIO_ENCAPSULATION_TYPE_PCM}
                .flatMap {profile -> profile.sampleRates.asSequence().flatMap {rate ->
                    profile.channelMasks.asSequence().map {mask -> MixerMode(rate,profile.format,mask)}
                }}.distinct().toList()
        }.getOrDefault(emptyList()) else emptyList()
        fun property(key:String,default:Int)=audio.getProperty(key)?.toIntOrNull()?.takeIf {it>0} ?: default
        val deviceClass=classify(d,directModes)
        return HardwareProfile(d.id,deviceClass,name(d,deviceClass),d.sampleRates,d.encodings,
            property(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE,48000),property(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER,256),modes,directModes)
    }
}
