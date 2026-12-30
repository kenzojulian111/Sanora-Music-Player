package com.sonora.core.audio

import android.content.Context
import android.media.AudioDeviceInfo.*
import com.sonora.audio.*
data class DeviceSettings(val key:String, val locked:Boolean, val backend:OutputBackend=OutputBackend.Auto, val mixerFree:Boolean=false) {
    /** Backward-compatible name for the existing per-route strict output lock. */
    val bitPerfectMode: Boolean get() = locked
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
        val key=p.settingsKey { prefs.contains("$it/lock") || prefs.contains("$it/backend") || prefs.contains("$it/mixerfree") }
        return DeviceSettings(key,prefs.getBoolean(key+"/lock",true),
            OutputBackend.entries.find {it.name==prefs.getString(key+"/backend",null)} ?: OutputBackend.Auto,
            prefs.getBoolean(key+"/mixerfree",false))
    }
    fun save(s:DeviceSettings)=prefs.edit().putBoolean(s.key+"/lock",s.locked).putBoolean(s.key+"/mixerfree",s.mixerFree).putString(s.key+"/backend",s.backend.name).apply()
}
