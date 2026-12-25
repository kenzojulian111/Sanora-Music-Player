package com.sonora.core.audio

import android.content.Context
import android.media.AudioDeviceInfo.*
import com.sonora.audio.*
import kotlin.math.pow

enum class ReplayGainMode { Off, Track, Album }
data class DeviceSettings(val key:String, val locked:Boolean, val mode:ReplayGainMode=ReplayGainMode.Off, val backend:OutputBackend=OutputBackend.Auto, val dither:Boolean=false, val mixerFree:Boolean=false) {
    /** Backward-compatible name for the existing per-route strict output lock. */
    val bitPerfectMode: Boolean get() = locked

    fun gain(tags:Map<String,List<String>>):Double {
        if(locked || mode==ReplayGainMode.Off) return 1.0
        fun number(field:String)=tags["REPLAYGAIN_"+mode.name.uppercase()+"_"+field]?.firstOrNull()?.trim()?.substringBefore(' ')?.toDoubleOrNull()?.takeIf {it.isFinite()}
        val db=number("GAIN") ?: return 1.0
        val peak=number("PEAK")?.takeIf {it>0} ?: 1.0
        return minOf(10.0.pow(db.coerceIn(-60.0,12.0)/20),1.0/peak)
    }
}
// Older releases keyed preferences by the display text, including their inferred DAC labels.
internal fun HardwareProfile.settingsKey(saved: (String) -> Boolean): String {
    val key = "$deviceClass/$displayName"
    if (saved(key)) return key
    val legacy = when (deviceType) {
        TYPE_USB_DEVICE, TYPE_USB_HEADSET, TYPE_USB_ACCESSORY -> "USB_DAC/" + HardwareAudioProfiler.productLabel("USB DAC", productName)
        TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES, TYPE_LINE_ANALOG, TYPE_AUX_LINE -> {
            val high = "HI_RES_WIRED_OR_DAP/Wired Headphones (Hi-Res DAC)"
            val standard = "STANDARD_INTERNAL/Wired Headset"
            if (deviceClass == HardwareDeviceClass.HI_RES_WIRED_OR_DAP || supportedSampleRates.isEmpty() ||
                directModes.any { it.rate > 48000 || it.encoding == 21 || it.encoding == 22 }) high else standard
        }
        TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_EARPIECE, TYPE_BLUETOOTH_A2DP, TYPE_BLE_HEADSET,
        TYPE_BLE_SPEAKER, TYPE_HDMI, TYPE_HDMI_ARC, TYPE_HDMI_EARC -> return key
        else -> "STANDARD_INTERNAL/" + productName.filterNot { it.isISOControl() }.trim().take(80).ifBlank { "Android output" }
    }
    return if (saved(legacy)) legacy else key
}

class DeviceAudioProfileStore(context:Context) {
    private val prefs=context.getSharedPreferences("audio_devices",0)
    fun load(p:HardwareProfile):DeviceSettings {
        val key=p.settingsKey { prefs.contains("$it/lock") || prefs.contains("$it/gain") || prefs.contains("$it/backend") || prefs.contains("$it/mixerfree") }
        return read(key)
    }
    // The Android media profile can change to speaker when usbfs claims the DAC.
    // Keep processing preferences for the direct path independent of that profile.
    fun loadDirectUsb() = read("usbfs/PCM")
    private fun read(key: String): DeviceSettings {
        return DeviceSettings(key,prefs.getBoolean(key+"/lock",true),
            ReplayGainMode.entries.find {it.name==prefs.getString(key+"/gain",null)} ?: ReplayGainMode.Off,
            OutputBackend.entries.find {it.name==prefs.getString(key+"/backend",null)} ?: OutputBackend.Auto, prefs.getBoolean(key+"/dither",false),
            prefs.getBoolean(key+"/mixerfree",false))
    }
    fun save(s:DeviceSettings)=prefs.edit().putBoolean(s.key+"/dither",s.dither).putBoolean(s.key+"/lock",s.locked).putBoolean(s.key+"/mixerfree",s.mixerFree).putString(s.key+"/gain",s.mode.name).putString(s.key+"/backend",s.backend.name).apply()
}
