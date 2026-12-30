package com.sonora.playback

import com.sonora.core.audio.usb.UsbAudioRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object HardwareVolumeRuntime { @Volatile var commands: HardwareVolumeCommands? = null }

/** Service-owned control transfers only. This class never reads or changes PCM. */
internal class HardwareVolumeCommands(private val scope: CoroutineScope) {
    private val lock = Mutex()

    fun setPercent(percent: Float, generation: Long = UsbAudioRuntime.outputGeneration) = change(generation) { percent }
    fun adjust(direction: Int) = change { it + direction.coerceIn(-1, 1) * 5f }

    private fun change(generation: Long = UsbAudioRuntime.outputGeneration, target: (Float) -> Float) {
        val endpoint = PlaybackRuntime.diagnostics.value.clientStream.usbDeviceId ?: return
        scope.launch {
            lock.withLock {
                if (!UsbAudioRuntime.directActive.value ||
                    PlaybackRuntime.diagnostics.value.clientStream.usbDeviceId != endpoint) return@withLock
                val current = UsbAudioRuntime.hardwareVolumePercent.value ?: return@withLock
                val value = target(current).coerceIn(0f, 100f)
                withContext(Dispatchers.IO) { UsbAudioRuntime.setHardwareVolumePercent(value, generation) }
            }
        }
    }
}
