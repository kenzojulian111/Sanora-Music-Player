package com.sonora.core.audio

import android.content.Context
import com.sonora.audio.*
import kotlin.math.pow

enum class ReplayGainMode { Off, Track, Album }
data class DeviceSettings(val key:String, val locked:Boolean, val mode:ReplayGainMode=ReplayGainMode.Off, val backend:OutputBackend=OutputBackend.Auto) {
    fun gain(tags:Map<String,List<String>>):Double {
        if(locked || mode==ReplayGainMode.Off) return 1.0
        fun number(field:String)=tags["REPLAYGAIN_"+mode.name.uppercase()+"_"+field]?.firstOrNull()?.trim()?.substringBefore(' ')?.toDoubleOrNull()?.takeIf {it.isFinite()}
        val db=number("GAIN") ?: return 1.0
        val peak=number("PEAK")?.takeIf {it>0} ?: 1.0
        return minOf(10.0.pow(db.coerceIn(-60.0,12.0)/20),1.0/peak)
    }
}
class DeviceAudioProfileStore(context:Context) {
    private val prefs=context.getSharedPreferences("audio_devices",0)
    fun load(p:HardwareProfile):DeviceSettings {
        val key=p.deviceClass.name+"/"+p.displayName
        return DeviceSettings(key,prefs.getBoolean(key+"/lock",p.deviceClass in listOf(HardwareDeviceClass.USB_DAC,HardwareDeviceClass.HI_RES_WIRED_OR_DAP)),
            ReplayGainMode.entries.find {it.name==prefs.getString(key+"/gain",null)} ?: ReplayGainMode.Off,
            OutputBackend.entries.find {it.name==prefs.getString(key+"/backend",null)} ?: OutputBackend.Auto)
    }
    fun save(s:DeviceSettings)=prefs.edit().putBoolean(s.key+"/lock",s.locked).putString(s.key+"/gain",s.mode.name).putString(s.key+"/backend",s.backend.name).apply()
}
