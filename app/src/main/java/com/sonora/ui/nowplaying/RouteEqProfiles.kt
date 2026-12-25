package com.sonora.ui.nowplaying

import android.content.Context
import android.media.AudioDeviceInfo
import com.sonora.audio.HardwareProfile
import com.sonora.core.audio.EqProfiles
import com.sonora.core.audio.EqSelection
import com.sonora.core.audio.eqRoute
import com.sonora.playback.PlaybackRuntime
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Follow the renderer's route key. Android can reassign an external device's port on reconnect. */
internal class RouteEqProfiles(context: Context) {
    private val prefs = context.getSharedPreferences("equalizer_v1", Context.MODE_PRIVATE)
    private val store = EqProfiles(context)

    // The sheet and service share one lock, so a delayed reconnect cannot undo a manual save.
    fun load(profile: HardwareProfile, slot: Int? = null): EqSelection = synchronized(lock) {
        val route = profile.eqRoute ?: return@synchronized EqSelection()
        val alias = profile.aliasKey()
        if (alias != null) {
            val previous = prefs.getString(alias, null)
            if (prefs.contains("$route/slot")) {
                // Index existing user profiles without changing their active slot or on/off state.
                if (previous == null) prefs.edit().putString(alias, route).apply()
            } else if (previous != null && previous.startsWith("${profile.deviceType}/") && prefs.contains("$previous/slot")) {
                restoreSlots(previous, route)
            }
        }
        store.load(route, slot)
    }

    fun save(profile: HardwareProfile, value: EqSelection): Boolean = synchronized(lock) {
        val route = profile.eqRoute ?: return@synchronized false
        if (!store.save(route, value)) return@synchronized false
        val alias = profile.aliasKey() ?: return@synchronized true
        prefs.edit().putString(alias, route).commit()
    }

    private fun restoreSlots(previous: String, route: String) {
        val saved = store.load(previous)
        if (saved.slot !in 1..3) return
        // Copy inactive slots first; only the final save should notify DSP and activate a slot.
        val editor = prefs.edit()
        for (i in 1..3) {
            if (i == saved.slot) continue
            prefs.getString("$previous/$i", null)?.let { editor.putString("$route/$i", it) }
        }
        if (editor.commit()) store.save(route, saved)
    }

    private fun HardwareProfile.aliasKey(): String? {
        if (deviceType !in externalTypes) return null
        val name = productName.trim().lowercase().replace(spaces, " ")
        if (name.isBlank() || name in genericNames) return null
        return "alias:" + UUID.nameUUIDFromBytes("$deviceType/$name".toByteArray())
    }

    private companion object {
        val lock = Any()
        val spaces = Regex("\\s+")
        val externalTypes = setOf(
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
        val genericNames = setOf("unknown", "headphones", "headset", "usb", "usb audio", "usb audio device",
            "usb headset", "usb dac", "usb device", "bluetooth", "bluetooth headset", "bluetooth audio")
    }
}

/** Runs in the playback service's scope, including when the editor is closed. */
internal suspend fun observeRouteEqProfiles(context: Context) = withContext(Dispatchers.IO) {
    val store = RouteEqProfiles(context)
    PlaybackRuntime.diagnostics.map { it.platformRoute.profile }
        .distinctUntilChanged { a, b ->
            a?.deviceId == b?.deviceId && a?.deviceType == b?.deviceType && a?.confidence == b?.confidence &&
                a?.eqEndpoint == b?.eqEndpoint && a?.productName == b?.productName && a?.connected == b?.connected
        }
        .collect { profile -> if (profile?.eqRoute != null) store.load(profile) }
}
