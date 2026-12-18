package com.sonora.core.audio.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A USB audio device as seen through UsbManager, with its parsed UAC descriptors. */
data class UsbAudioDeviceInfo(
    val deviceId: Int,
    val vendorId: Int,
    val productId: Int,
    val manufacturer: String?,
    val product: String?,
    val serial: String?,
    val hasPermission: Boolean,
    val descriptors: UsbAudioDescriptorSet,
) {
    val displayName: String
        get() = listOfNotNull(
            manufacturer?.takeIf { it.isNotBlank() },
            product?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "USB audio device" }
    val playbackCapable: Boolean get() = descriptors.playbackStreams.isNotEmpty()
    val uacLabel: String get() = when {
        descriptors.isUac3 -> "UAC3"
        descriptors.isUac2 -> "UAC2"
        descriptors.control?.version == 0x0100 -> "UAC1"
        else -> "UAC" // unpermitted/unparsed: the version is not known yet
    }
}

/**
 * Enumerates USB audio-class devices, parses their Audio Class descriptors and
 * requests USB permission. Owns no audio stream itself: output phases use the
 * device's isochronous endpoint (via UsbDeviceConnection) once permission is
 * granted. Every rate decision must stay exact: SONORA never resamples.
 */
class UsbAudioRouteManager(context: Context) {
    companion object {
        const val ACTION_USB_PERMISSION = "com.sonora.core.audio.usb.PERMISSION"

        fun isAudioDevice(device: UsbDevice): Boolean =
            device.deviceClass == UsbConstants.USB_CLASS_AUDIO ||
                (0 until device.interfaceCount).any {
                    device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_AUDIO
                }

        fun intentDevice(intent: Intent): UsbDevice? =
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }

    private val context = context.applicationContext
    private val usb = context.getSystemService(UsbManager::class.java)
    private val _devices = MutableStateFlow<List<UsbAudioDeviceInfo>>(emptyList())
    val devices: StateFlow<List<UsbAudioDeviceInfo>> = _devices.asStateFlow()
    private val attached = mutableMapOf<Int, UsbDevice>()
    private val permissionRequested = mutableSetOf<Int>()
    private var receiver: BroadcastReceiver? = null

    /** Registers attach/detach/permission receivers and enumerates what is already plugged in. */
    fun start() {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED,
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> refresh()
                    ACTION_USB_PERMISSION -> {
                        val device = intentDevice(intent) ?: return
                        // Clear on denial too: otherwise one refusal would
                        // block every later "Grant USB access" tap until the
                        // process restarts.
                        permissionRequested -= device.deviceId
                        refresh()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, filter, Context.RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(r, filter)
        receiver = r
        refresh()
    }

    fun stop() {
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        attached.clear()
        _devices.value = emptyList()
    }

    /** Re-reads UsbManager state. Cheap enough to call from attach/detach broadcasts. */
    fun refresh() {
        val audioDevices = usb.deviceList.values
            .filter { it.deviceId != 0 && isAudioDevice(it) }
            .sortedBy { it.deviceId }
        attached.apply {
            clear()
            putAll(audioDevices.associateBy { it.deviceId })
        }
        _devices.value = audioDevices.map { device ->
            val permitted = usb.hasPermission(device)
            UsbAudioDeviceInfo(
                deviceId = device.deviceId,
                vendorId = device.vendorId,
                productId = device.productId,
                manufacturer = runCatching { device.manufacturerName }.getOrNull(),
                product = runCatching { device.productName }.getOrNull(),
                serial = runCatching { device.serialNumber }.getOrNull(),
                hasPermission = permitted,
                // Raw descriptors are only readable through an open connection,
                // which needs USB permission. Before that the audio framework's
                // AudioDeviceInfo remains the only capability source.
                descriptors = if (permitted) readDescriptors(device) else UsbAudioDescriptorSet(),
            )
        }
    }

    private fun readDescriptors(device: UsbDevice): UsbAudioDescriptorSet {
        val connection = runCatching { usb.openDevice(device) }.getOrNull() ?: return UsbAudioDescriptorSet()
        return try {
            connection.rawDescriptors?.let(UsbAudioDescriptorParser::parse) ?: UsbAudioDescriptorSet()
        } catch (_: Throwable) {
            UsbAudioDescriptorSet()
        } finally {
            runCatching { connection.close() }
        }
    }

    /**
     * Asks the system for USB access. Returns true when permission is already
     * held; false means a dialog was requested and [devices] updates after the
     * user answers.
     */
    fun requestPermission(deviceId: Int): Boolean {
        val device = attached[deviceId] ?: return false
        if (usb.hasPermission(device)) return true
        if (!permissionRequested.add(deviceId)) return false
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        usb.requestPermission(device, PendingIntent.getBroadcast(context, deviceId, intent, flags))
        return false
    }

    /** Opens the device connection after permission is granted; null otherwise. */
    fun openConnection(deviceId: Int): UsbDeviceConnection? {
        val device = attached[deviceId] ?: return null
        if (!usb.hasPermission(device)) return null
        return usb.openDevice(device)
    }

    /** The framework device behind a [devices] entry, for interface enumeration. */
    fun device(deviceId: Int): UsbDevice? = attached[deviceId]
}

/** Compact capability summary for Signal Path and logs. */
fun UsbAudioDeviceInfo.capabilitySummary(): String {
    val d = descriptors
    val formats = d.playbackStreams.flatMap { it.formats }.distinct()
    val channels = formats.map { it.channels }.filter { it > 0 }.maxOrNull()
    val bits = formats.map { it.bitResolution }.filter { it > 0 }.maxOrNull()
    val rates = when {
        d.sampleRates.isNotEmpty() -> d.sampleRates.joinToString(",") { "${it / 1000.0}kHz" }
        d.sampleRatesRequireQuery -> "rates via clock query"
        else -> "no playback formats"
    }
    return listOfNotNull(
        uacLabel,
        channels?.let { "${it}ch" },
        bits?.let { "${it}bit" },
        rates,
        if (d.hasVolumeControl) "HW volume" else null,
    ).joinToString(" · ")
}
