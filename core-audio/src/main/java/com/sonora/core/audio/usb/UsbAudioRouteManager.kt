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
import android.media.AudioManager
import android.os.Build
import com.sonora.core.audio.NativeEngine
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * A voluntary refresh must neither invalidate a playback snapshot nor queue a second
 * open behind a live stream. A new attachment or permission grant has no snapshot
 * yet, so let it wait for the previous owner's close and recheck identity afterwards.
 */
internal suspend fun <T : Any> Mutex.withDescriptorLease(refreshing: Boolean, read: suspend () -> T?): T? {
    if (refreshing) {
        if (!tryLock()) return null
    } else lock()
    return try { read() } finally { unlock() }
}

internal fun usbPermissionFlags(sdk: Int) = PendingIntent.FLAG_ONE_SHOT or
    if (sdk >= 31) PendingIntent.FLAG_MUTABLE else 0

enum class UsbSpeed(val label: String) {
    UNKNOWN("Unknown"), LOW("Low-Speed"), FULL("Full-Speed"), HIGH("High-Speed"), SUPER("SuperSpeed"), SUPER_PLUS("SuperSpeed+")
}

/** The provider borrows this connection only during a read. */
fun interface UsbSpeedReader {
    fun read(connection: UsbDeviceConnection): UsbSpeed
}

sealed interface UsbDescriptorRead {
    data object Idle : UsbDescriptorRead
    data object WaitingForPermission : UsbDescriptorRead
    data object Denied : UsbDescriptorRead
    data object Reading : UsbDescriptorRead
    data object Failed : UsbDescriptorRead
    data object Empty : UsbDescriptorRead
    class Ready(val bytes: ByteArray) : UsbDescriptorRead {
        // Binary descriptor layout only. Never request or persist a serial string.
        val fingerprint: String by lazy {
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(java.util.Locale.ROOT, it) }
        }
    }
}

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
    val speed: UsbSpeed = UsbSpeed.UNKNOWN,
    val attachmentId: Long = 0,
    val read: UsbDescriptorRead = UsbDescriptorRead.Idle,
    val speedDiagnostic: String? = null,
    /** Android exposes interface endpoints before permission to read raw descriptors. */
    val hasStreamingOut: Boolean = false,
) {
    val displayName: String
        get() = listOfNotNull(
            manufacturer?.takeIf { it.isNotBlank() },
            product?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "USB audio device" }
    // This exact U2 layout includes the separate IF 3 HID report interface. A VID:PID
    // match alone cannot establish which kind of cable control Android enumerated.
    val hasAb13xCableRemote: Boolean get() = hasPermission && vendorId == 0x001F && productId == 0x0B21 &&
        (read as? UsbDescriptorRead.Ready)?.fingerprint == "33cfe2cfbe556d91a5105fddc24e33455cbf596f1061109e54471def0e492949"
    val playbackCapable: Boolean get() = descriptors.playbackStreams.isNotEmpty()
    internal val playbackAttached: Boolean get() = hasStreamingOut || playbackCapable
    val uacLabel: String get() = when {
        descriptors.isUac3 -> "UAC3"
        descriptors.isUac2 -> "UAC2"
        descriptors.control?.version == 0x0100 -> "UAC1"
        else -> "UAC" // unpermitted/unparsed: the version is not known yet
    }
}

/**
 * Main-thread owner of discovery and permission requests. A descriptor read
 * borrows one temporary connection on IO, never a streaming interface.
 */
class UsbAudioRouteManager(
    context: Context,
    private val speedReader: UsbSpeedReader? = null,
    private val permissionIntentFactory: (String) -> Intent = ::Intent,
) {
    companion object {
        const val ACTION_USB_PERMISSION = "com.sonora.core.audio.usb.PERMISSION"
        private const val EXTRA_REQUEST = "com.sonora.core.audio.usb.REQUEST"
        private val requestIds = AtomicInteger()
        private const val PERMISSION_TIMEOUT_MS = 60_000L
        // Shared across Activity recreation. A canceled test retains ownership until its finally runs.
        internal val openReleaseLock = Mutex()
        private val attachments = AtomicLong()

        fun isAudioDevice(device: UsbDevice): Boolean =
            device.deviceClass == UsbConstants.USB_CLASS_AUDIO ||
                (0 until device.interfaceCount).any {
                    device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_AUDIO
                }

        private fun hasStreamingOut(device: UsbDevice) = (0 until device.interfaceCount).any { index ->
            val stream = device.getInterface(index)
            stream.interfaceClass == UsbConstants.USB_CLASS_AUDIO && stream.interfaceSubclass == 2 &&
                (0 until stream.endpointCount).any { endpoint ->
                    val ep = stream.getEndpoint(endpoint)
                    ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.direction == UsbConstants.USB_DIR_OUT &&
                        (ep.attributes shr 4) and 3 == 0
                }
        }

        fun intentDevice(intent: Intent): UsbDevice? =
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }

    private val context = context.applicationContext
    private val usb = context.getSystemService(UsbManager::class.java)
    private val _devices = MutableStateFlow<List<UsbAudioDeviceInfo>>(emptyList())
    val devices: StateFlow<List<UsbAudioDeviceInfo>> = _devices.asStateFlow()
    private val toneController = UsbToneController(this.context, openReleaseLock) { info ->
        devices.value.any { it === info }
    }
    val tone: StateFlow<UsbToneStatus> = toneController.status

    fun canTestTone(info: UsbAudioDeviceInfo) = info.read is UsbDescriptorRead.Ready &&
        runCatching { UsbToneSetup.validate(info) }.isSuccess

    /** Only called by the explicit Raw button. Neither a probe nor a grant can start audio. */
    fun startTone(info: UsbAudioDeviceInfo, gainDb: Int) = toneController.start(attached[info.deviceId], info, gainDb)
    fun stopTone() = toneController.stop()
    fun clearToneReport() = toneController.clear()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val attached = mutableMapOf<Int, UsbDevice>()
    private val jobs = mutableMapOf<Int, Job>()
    private val permissionRequested = mutableMapOf<Int, Int>() // device ID -> unique request ID
    private var receiver: BroadcastReceiver? = null

    fun start() {
        if (receiver != null || usb == null) return // USB host is optional.
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (receiver !== this) return
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> refresh()
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        val id = intentDevice(intent)?.deviceId
                        if (id == null) refresh() else detach(id)
                    }
                    ACTION_USB_PERMISSION -> {
                        val token = intent.getIntExtra(EXTRA_REQUEST, -1)
                        val id = permissionRequested.entries.firstOrNull { it.value == token }?.key ?: return
                        val returned = intentDevice(intent)
                        if (returned != null && returned.deviceId != id) return
                        finishPermission(id, token)
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(r, filter)
        receiver = r
        refresh()
    }

    /** Await borrowed descriptor connections when their dispatcher is being torn down. */
    suspend fun stopAndJoin() {
        val reads = scope.coroutineContext[Job]!!.children.toList()
        stop()
        reads.joinAll()
    }

    fun stop() {
        stopTone()
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
        scope.coroutineContext.cancelChildren()
        jobs.clear()
        permissionRequested.clear()
        attached.clear()
        _devices.value = emptyList()
    }

    private fun detach(id: Int) {
        devices.value.firstOrNull { it.deviceId == id }?.let { DirectUsbRuntime.detached(it.attachmentId) }
        toneController.stop(detachedId = id)
        permissionRequested.remove(id)
        jobs.remove(id)?.cancel()
        attached.remove(id)
        _devices.value = devices.value.filterNot { it.deviceId == id }
    }

    private fun publish(info: UsbAudioDeviceInfo) {
        _devices.value = devices.value.map { if (it.attachmentId == info.attachmentId) info else it }
    }

    /** Keep a successful read across unrelated broadcasts. Never reuse it after detach. */
    fun refresh() {
        if (receiver == null) return
        val current = usb.deviceList.values.filter(::isAudioDevice).associateBy { it.deviceId }
        for ((id, old) in attached.toMap()) {
            val device = current[id]
            if (device == null || old.vendorId != device.vendorId || old.productId != device.productId ||
                old.deviceName != device.deviceName) detach(id)
        }
        val previous = devices.value.associateBy { it.deviceId }
        attached.putAll(current)
        _devices.value = current.values.sortedBy { it.deviceId }.map { device ->
            val id = device.deviceId
            val permitted = usb.hasPermission(device)
            val old = previous[id]
            if (old != null && old.hasPermission == permitted) return@map old
            if (!permitted && old?.hasPermission == true) DirectUsbRuntime.permissionLost(old.attachmentId)
            if (!permitted && id == tone.value.deviceId) stopTone()
            jobs.remove(id)?.cancel()
            permissionRequested.remove(id)
            UsbAudioDeviceInfo(
                deviceId = id,
                vendorId = device.vendorId,
                productId = device.productId,
                manufacturer = runCatching { device.manufacturerName }.getOrNull(),
                product = runCatching { device.productName }.getOrNull(),
                serial = null,
                hasPermission = permitted,
                descriptors = UsbAudioDescriptorSet(),
                attachmentId = old?.attachmentId ?: attachments.incrementAndGet(),
                hasStreamingOut = hasStreamingOut(device),
            )
        }
        devices.value.filter { it.hasPermission && it.read == UsbDescriptorRead.Idle }.forEach(::readDescriptors)
    }

    /** Diagnostics may refresh an existing grant, never prompt or retry a denial. */
    fun refreshDescriptors(attachmentId: Long) {
        if (tone.value.active || DirectUsbRuntime.status.value.busy) return
        refresh()
        val info = devices.value.firstOrNull { it.attachmentId == attachmentId } ?: return
        if (info.hasPermission && info.read != UsbDescriptorRead.Reading) readDescriptors(info)
    }

    /** Only the explicit Grant USB Access action may create a dialog. */
    fun requestPermission(deviceId: Int): Boolean {
        if (tone.value.active || DirectUsbRuntime.status.value.busy) return false
        val info = devices.value.firstOrNull { it.deviceId == deviceId } ?: return false
        val device = attached[deviceId] ?: return false
        if (info.read == UsbDescriptorRead.Reading || deviceId in permissionRequested) return info.hasPermission
        if (usb.hasPermission(device)) {
            readDescriptors(info.copy(hasPermission = true))
            return true
        }
        val token = requestIds.incrementAndGet()
        val intent = permissionIntentFactory(ACTION_USB_PERMISSION)
            .setPackage(context.packageName).putExtra(EXTRA_REQUEST, token)
        val flags = usbPermissionFlags(Build.VERSION.SDK_INT)
        val waiting = info.copy(hasPermission = false, descriptors = UsbAudioDescriptorSet(),
            speed = UsbSpeed.UNKNOWN, speedDiagnostic = null, read = UsbDescriptorRead.WaitingForPermission)
        publish(waiting)
        permissionRequested[deviceId] = token
        jobs[deviceId] = scope.launch {
            delay(PERMISSION_TIMEOUT_MS)
            finishPermission(deviceId, token)
        }
        try {
            usb.requestPermission(device, PendingIntent.getBroadcast(context, token, intent, flags))
        } catch (_: RuntimeException) {
            permissionRequested.remove(deviceId)
            jobs.remove(deviceId)?.cancel()
            publish(waiting.copy(read = UsbDescriptorRead.Failed))
        }
        return false
    }

    private fun finishPermission(id: Int, token: Int) {
        if (permissionRequested[id] != token) return
        permissionRequested.remove(id)
        jobs.remove(id)?.cancel()
        val info = devices.value.firstOrNull { it.deviceId == id } ?: return
        val device = attached[id] ?: return
        // Some devices omit EXTRA_DEVICE or EXTRA_PERMISSION_GRANTED.
        val current = usb.deviceList[device.deviceName]
        if (current == null || current.deviceId != id || current.vendorId != device.vendorId || current.productId != device.productId) {
            refresh()
            return
        }
        if (usb.hasPermission(current)) readDescriptors(info.copy(hasPermission = true))
        else publish(info.copy(read = UsbDescriptorRead.Denied))
    }

    private fun readDescriptors(info: UsbAudioDeviceInfo) {
        if (tone.value.active && tone.value.deviceId == info.deviceId) return
        val device = attached[info.deviceId] ?: return
        val reading = info.copy(read = UsbDescriptorRead.Reading, descriptors = UsbAudioDescriptorSet(),
            speed = UsbSpeed.UNKNOWN, speedDiagnostic = null)
        val refreshing = info.read is UsbDescriptorRead.Ready
        if (!refreshing) publish(reading)
        // Raw's snapshot() observes Reading synchronously. For a cached device, acquire
        // the same lease as DirectUsbSink before publishing any change to its identity.
        val start = if (refreshing) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT
        val job = scope.launch(start = start) {
            val result = openReleaseLock.withDescriptorLease(refreshing) {
                if (refreshing) publish(reading)
                if (devices.value.none { it === reading }) return@withDescriptorLease null
                withContext(Dispatchers.IO) { readOnce(device, reading) }
            } ?: return@launch
            if (devices.value.none { it === reading }) return@launch
            jobs.remove(info.deviceId)
            publish(result)
        }
        if (!job.isCompleted) jobs[info.deviceId] = job
    }

    private fun readOnce(device: UsbDevice, info: UsbAudioDeviceInfo): UsbAudioDeviceInfo {
        return try {
            // A late or forged broadcast is never authority to open a device.
            val current = usb.deviceList[device.deviceName]
            if (current == null || current.deviceId != info.deviceId || current.vendorId != info.vendorId ||
                current.productId != info.productId) return info.copy(read = UsbDescriptorRead.Failed)
            if (!usb.hasPermission(current)) return info.copy(hasPermission = false, read = UsbDescriptorRead.Denied)
            val connection = usb.openDevice(current) ?: return info.copy(read = UsbDescriptorRead.Failed)
            val trace = if (speedReader == null) UsbConnectionTrace("descriptors", connection, info.attachmentId) else null
            val bytes: ByteArray?
            val measurement: UsbSpeedMeasurement
            try {
                bytes = connection.rawDescriptors
                measurement = try {
                    speedReader?.let { UsbSpeedMeasurement(it.read(connection), "") } ?: UsbSpeedMeasurement.read(connection)
                } catch (e: Exception) {
                    UsbSpeedMeasurement(UsbSpeed.UNKNOWN, "Speed unavailable · ${e.javaClass.simpleName}")
                }
            } finally {
                connection.closeWithTrace(trace, "descriptor read")
            }
            if (bytes == null || bytes.isEmpty()) return info.copy(read = UsbDescriptorRead.Empty)
            info.copy(descriptors = UsbAudioDescriptorParser.parse(bytes), speed = measurement.speed,
                speedDiagnostic = measurement.diagnostic.takeIf { it.isNotEmpty() }, read = UsbDescriptorRead.Ready(bytes))
        } catch (_: SecurityException) {
            info.copy(hasPermission = false, read = UsbDescriptorRead.Denied)
        } catch (_: RuntimeException) {
            info.copy(read = UsbDescriptorRead.Failed)
        }
    }

    /** Explicit Raw action only. Never called by attachment, permission broadcasts or playback. */
    suspend fun testOpenRelease(info: UsbAudioDeviceInfo, progress: (Int) -> Unit): String {
        val device = attached[info.deviceId] ?: return "U3 FAIL · device detached"
        val raw = (info.read as? UsbDescriptorRead.Ready)?.bytes ?: return "U3 FAIL · probe descriptors first"
        val descriptor = info.descriptors.device
        if (descriptor?.vendorId != device.vendorId || descriptor.productId != device.productId) {
            return "U3 FAIL · device identity changed"
        }
        if (!openReleaseLock.tryLock()) return "U3 FAIL · USB test already running"
        return try {
            withContext(Dispatchers.IO) {
                if (!NativeEngine.available) return@withContext "U3 FAIL · native USB support unavailable"
                val monitor = UsbFdMonitor(device.deviceName)
                val audio = context.getSystemService(AudioManager::class.java)
                val worker = coroutineContext
                UsbOpenReleaseTest.run(info, guard = {
                    worker.ensureActive()
                    check(devices.value.any { it === info }) { "Device detached or changed" }
                }, open = {
                    check(usb.hasPermission(device)) { "USB permission lost" }
                    check(audio != null && !audio.isMusicActive && audio.mode == AudioManager.MODE_NORMAL &&
                        audio.activeRecordingConfigurations.isEmpty()) { "Stop playback, calls and recording before testing USB" }
                    val connection = usb.openDevice(device) ?: error("USB open failed")
                    UsbProbeConnection(connection, raw, monitor, UsbConnectionTrace("probe", connection, info.attachmentId))
                }, count = monitor::count, progress = progress)
            }
        } finally {
            openReleaseLock.unlock()
        }
    }

    /** Legacy raw output has no exclusive lease and must stay disabled. */
    fun openConnection(deviceId: Int): UsbDeviceConnection? {
        UsbAudioRuntime.requireLegacyPlaybackEnabled()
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
