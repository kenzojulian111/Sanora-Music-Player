package com.sonora.core.audio

import android.content.Context
import com.sonora.audio.HardwareProfile
import com.sonora.audio.RouteConfidence
import java.util.concurrent.atomic.AtomicLong

val HardwareProfile.eqRoute: String?
    get() = if (connected && confidence == RouteConfidence.ROUTED) "$deviceType/$eqEndpoint" else null

data class EqSelection(val slot:Int = 1, val enabled:Boolean = false, val eq:Equalizer = Equalizer())

class EqProfiles(context:Context) {
    private val prefs = context.getSharedPreferences("equalizer_v1", Context.MODE_PRIVATE)

    fun load(route:String, slot:Int? = null):EqSelection {
        val active = prefs.getInt("$route/slot",1)
        val id = slot ?: active
        val text = prefs.getString("$route/$id",null)
        val eq = text?.let { runCatching { Equalizer.parse(it) }.getOrNull() }
        return EqSelection(id,eq != null && id == active && prefs.getBoolean("$route/on",false),eq ?: Equalizer())
    }

    fun save(route:String, value:EqSelection):Boolean {
        require(value.slot in 1..3)
        val ok = prefs.edit().putInt("$route/slot",value.slot).putBoolean("$route/on",value.enabled)
            .putString("$route/"+value.slot,value.eq.apo()).commit()
        revision.incrementAndGet()
        return ok
    }

    companion object {
        internal val revision = AtomicLong()
        fun compare(held:Boolean) = NativeEngine.compareEq(held)
    }
}
