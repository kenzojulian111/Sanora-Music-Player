package com.sonora.core.audio.usb

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioManager
import com.sonora.core.audio.NativeEngine
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Main-thread entry points. Keep the FD owner alive through cleanup even if the UI disappears. */
internal class UsbToneController(
    private val context: Context,
    private val lock: Mutex,
    private val current: (UsbAudioDeviceInfo) -> Boolean,
) {
    private val state = MutableStateFlow(UsbToneStatus())
    val status = state.asStateFlow()
    private var active: Run? = null

    fun clear() {
        if (active == null) state.value = UsbToneStatus()
    }

    fun stop(detachedId: Int? = null) {
        val run = active ?: return
        if (detachedId != null && detachedId != run.device.deviceId) return
        if (detachedId != null) run.detached = true
        run.stop = true
        NativeEngine.usbToneStop(run.detached)
        state.value = state.value.copy(stopping = true)
    }

    fun start(device: UsbDevice?, info: UsbAudioDeviceInfo, gainDb: Int) {
        if (active != null) return
        fun fail(message: String) { state.value = UsbToneStatus(report = "U4 FAIL · $message") }
        val raw = (info.read as? UsbDescriptorRead.Ready)?.bytes
        if (device == null || raw == null || !current(info) || device.vendorId != info.vendorId ||
            device.productId != info.productId) return fail("Device changed · probe again")
        if (gainDb != -40 && gainDb != -35 && gainDb != -30) return fail("Invalid gain")
        val target = runCatching { UsbToneSetup.validate(info) }.getOrElse { return fail(it.message ?: "Invalid profile") }
        if (!NativeEngine.available) return fail("Native USB support unavailable")
        if (!lock.tryLock()) return fail("USB test already running")
        val run = Run(device, gainDb)
        // This scope is independent of the route manager's descriptor jobs. stop() signals
        // the native queue instead of cancelling the coroutine that must release the FD.
        CoroutineScope(Dispatchers.Main).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                NativeEngine.usbToneReset()
                active = run
                state.value = UsbToneStatus(active = true, deviceId = device.deviceId, report = "U4 · Preparing · $gainDb dB")
                val monitor = launch {
                    while (active === run) {
                        delay(250)
                        val report = withContext(Dispatchers.IO) { run.report(finished = false) }
                        if (active === run) state.value = state.value.copy(report = report)
                    }
                }
                try {
                    // Never change the scheduling policy of a pooled coroutine thread.
                    Executors.newSingleThreadExecutor { Thread(it, "Sonora-U4") }.asCoroutineDispatcher().use { worker ->
                        val report = withContext(worker) { run.execute(info, raw, target) }
                        state.value = UsbToneStatus(deviceId = device.deviceId, report = report)
                    }
                } finally {
                    monitor.cancel()
                }
            } catch (e: Exception) {
                fail(e.message ?: e.javaClass.simpleName)
            } finally {
                active = null
                lock.unlock()
            }
        }
    }

    private inner class Run(val device: UsbDevice, val gainDb: Int) {
        private val fd = UsbFdMonitor(device.deviceName)
        @Volatile var detached = false
        @Volatile var stop = false
        @Volatile private var trace = ""
        @Volatile private var before: UsbFdCount? = null

        private fun count() = runCatching { fd.count() }.getOrNull()

        fun report(finished: Boolean, failure: String? = null) = UsbToneCounters(NativeEngine.usbToneStats())
            .report(gainDb, trace, before, count(), finished, stop, detached, failure)

        fun execute(info: UsbAudioDeviceInfo, raw: ByteArray, target: UsbProbeTarget): String {
            val usb = context.getSystemService(UsbManager::class.java)
            val audio = context.getSystemService(AudioManager::class.java)
            val log = StringBuilder()
            fun checkRunning() {
                if (stop) throw CancellationException("Stop requested")
                check(current(info)) { "USB device detached or changed" }
            }
            var failure: String? = null
            before = count()
            try {
                checkRunning()
                check(usb != null && usb.hasPermission(device)) { "USB permission lost" }
                check(audio != null && !audio.isMusicActive && audio.mode == AudioManager.MODE_NORMAL &&
                    audio.activeRecordingConfigurations.isEmpty()) { "Stop playback, calls and recording before testing USB" }
                val connection = usb.openDevice(device) ?: error("USB open failed")
                val owner = UsbConnectionTrace("tone", connection, info.attachmentId)
                val port = UsbToneConnection(connection, device, raw, fd, owner) {
                    when {
                        detached -> "detached"
                        stop -> "stop"
                        else -> "tone session ended"
                    }
                }
                UsbToneSession.run(port, target, gainDb,
                    checkRunning = ::checkRunning, detached = {
                        if (!detached && runCatching { usb.deviceList[device.deviceName] == null }.getOrDefault(false)) {
                            detached = true
                        }
                        detached
                    }, log = log, started = { trace = it })
            } catch (e: Exception) {
                if (e !is CancellationException || !stop || e.suppressed.isNotEmpty()) {
                    failure = (listOf(e) + e.suppressed).joinToString(" · ") { it.message ?: it.javaClass.simpleName }
                }
            }
            trace = log.toString()
            return report(finished = true, failure)
        }
    }
}
