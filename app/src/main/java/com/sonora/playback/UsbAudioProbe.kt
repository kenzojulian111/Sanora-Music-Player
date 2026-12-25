package com.sonora.playback

import com.sonora.core.audio.usb.UsbAudioDeviceInfo
import com.sonora.core.audio.usb.UsbAudioRouteManager
import com.sonora.core.audio.usb.UsbDescriptorRead
import kotlinx.coroutines.CancellationException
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
        // A completed test is historical. A detach failure must remain copyable after unplug.
        class TestReport(val text: String) : Result
    }

    /** Called on Main. Android may reuse deviceId after a detach, even for an identical DAC. */
    private suspend fun snapshot(device: UsbAudioDeviceInfo, refresh: Boolean): UsbAudioDeviceInfo? {
        val current = devices.value.find { it.attachmentId == device.attachmentId } ?: return null
        if (current.hasPermission && (refresh || current.read !is UsbDescriptorRead.Ready)) {
            manager.refreshDescriptors(current.attachmentId)
        }
        return devices.map { list -> list.find { it.attachmentId == device.attachmentId } }
            .first { it?.read != UsbDescriptorRead.WaitingForPermission && it?.read != UsbDescriptorRead.Reading }
    }

    suspend fun testOpenRelease(device: UsbAudioDeviceInfo, progress: (Int) -> Unit): Result {
        val current = snapshot(device, refresh = false) ?: return Result.Detached
        if (!current.hasPermission) return Result.Denied
        if (current.read !is UsbDescriptorRead.Ready) return Result.Failed
        if (PlaybackRuntime.session.value?.playWhenReady == true) {
            return Result.TestReport("U3 FAIL · Stop playback before testing USB")
        }
        return try {
            Result.TestReport(manager.testOpenRelease(current, progress))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.TestReport("U3 FAIL · ${e.javaClass.simpleName}")
        }
    }

    suspend fun probe(device: UsbAudioDeviceInfo): Result {
        val snapshot = snapshot(device, refresh = true) ?: return Result.Detached
        if (!snapshot.hasPermission) return Result.Denied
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
    fun copyText(result: Result?): String? = when (result) {
        is Result.Report -> result.takeIf { isCurrent(it.source) }?.text
        is Result.TestReport -> result.text
        else -> null
    }
}
