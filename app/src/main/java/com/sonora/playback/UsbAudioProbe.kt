package com.sonora.playback

import com.sonora.core.audio.usb.UsbAudioDeviceInfo
import com.sonora.core.audio.usb.UsbAudioRouteManager
import com.sonora.core.audio.usb.UsbDescriptorRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Raw diagnostics use the Activity's existing permission receiver and descriptor reader. */
internal class UsbAudioProbe(private val manager: UsbAudioRouteManager) {
    val devices = manager.devices

    sealed interface Result {
        data object Detached : Result
        data object Denied : Result
        data object Empty : Result
        data object Failed : Result
        class Report(val source: UsbAudioDeviceInfo, val text: String) : Result
    }

    /** Called on Main. Android may reuse deviceId after a detach, even for an identical DAC. */
    suspend fun probe(device: UsbAudioDeviceInfo): Result {
        if (devices.value.none { it.attachmentId == device.attachmentId }) return Result.Detached
        manager.requestPermission(device.deviceId)
        val snapshot = devices.map { list -> list.find { it.attachmentId == device.attachmentId } }
            .first { it?.read != UsbDescriptorRead.WaitingForPermission && it?.read != UsbDescriptorRead.Reading }
            ?: return Result.Detached
        return when (val read = snapshot.read) {
            UsbDescriptorRead.Denied -> Result.Denied
            UsbDescriptorRead.Empty -> Result.Empty
            is UsbDescriptorRead.Ready -> {
                val text = withContext(Dispatchers.Default) { usbDescriptorReport(snapshot, read.bytes) }
                if (isCurrent(snapshot)) Result.Report(snapshot, text) else Result.Detached
            }
            else -> Result.Failed
        }
    }

    private fun isCurrent(snapshot: UsbAudioDeviceInfo) =
        snapshot.hasPermission && devices.value.any { it === snapshot }

    /** Recheck at the click itself, even if Compose has yet to remove the card. */
    fun copyText(result: Result?): String? =
        (result as? Result.Report)?.takeIf { isCurrent(it.source) }?.text
}
