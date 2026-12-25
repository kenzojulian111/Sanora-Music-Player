package com.sonora.core.audio.usb

import android.hardware.usb.UsbDeviceConnection
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.sonora.core.audio.NativeEngine
import java.io.File

/** Capture the borrowed fd while valid. The worker logs only at ownership boundaries. */
internal class UsbConnectionTrace(owner: String, connection: UsbDeviceConnection, attachment: Long, session: Long? = null) {
    private val label = "owner=$owner fd=${connection.fileDescriptor} attachment=$attachment session=${session ?: "-"}"

    init {
        Log.i("SonoraUSB", "open $label isForeground=${DirectUsbRuntime.isForeground}")
    }

    fun closed(reason: String, cleanupFailed: Boolean) {
        Log.i("SonoraUSB", "close $label isForeground=${DirectUsbRuntime.isForeground} " +
            "cleanupFailed=$cleanupFailed closeReason=$reason")
    }
}

internal fun UsbDeviceConnection.closeWithTrace(trace: UsbConnectionTrace?, reason: String) {
    try {
        close()
    } catch (failure: Exception) {
        trace?.closed(reason, cleanupFailed = true)
        throw failure
    }
    trace?.closed(reason, cleanupFailed = false)
}

internal data class UsbSpeedMeasurement(val speed: UsbSpeed, val diagnostic: String) {
    companion object {
        fun read(connection: UsbDeviceConnection): UsbSpeedMeasurement {
            if (!NativeEngine.available) return UsbSpeedMeasurement(UsbSpeed.UNKNOWN, "usbfs unavailable")
            return decode(NativeEngine.usbProbeSpeed(connection.fileDescriptor))
        }

        fun decode(raw: IntArray): UsbSpeedMeasurement {
            val speed = when (raw[0]) {
                1 -> UsbSpeed.LOW
                2 -> UsbSpeed.FULL
                3 -> UsbSpeed.HIGH
                5 -> UsbSpeed.SUPER
                6 -> UsbSpeed.SUPER_PLUS
                else -> UsbSpeed.UNKNOWN
            }
            fun status(value: Int) = if (value < 0) "$value (errno ${-value})" else value.toString()
            val diagnostic = "GET_SPEED=${status(raw[1])} · CONNINFO_EX.speed=${status(raw[2])} · CONNECTINFO.slow=${status(raw[3])}"
            return UsbSpeedMeasurement(speed, diagnostic)
        }
    }
}

/** Count the app's FDs and separately those pointing to this device. Other app activity can change the total. */
internal class UsbFdMonitor(private val path: String) {
    private val directory = File("/proc/self/fd")
    @Volatile private var available = true

    fun observeOpen(fd: Int) {
        // A hidden procfs must never be reported as a successful zero-leak check.
        if (runCatching { Os.readlink("/proc/self/fd/$fd") }.getOrNull() != path) available = false
    }

    fun count(): UsbFdCount? {
        if (!available) return null
        val names = directory.list() ?: return null
        var device = 0
        var event = 0
        var timer = 0
        var total = 0
        for (name in names) {
            try {
                when (Os.readlink("/proc/self/fd/$name")) {
                    path -> device++
                    "anon_inode:[eventfd]" -> event++
                    "anon_inode:[timerfd]" -> timer++
                }
                total++
            } catch (e: ErrnoException) {
                // The enumeration directory itself and unrelated transient FDs can close before readlink.
                if (e.errno != OsConstants.ENOENT) return null
            }
        }
        return UsbFdCount(total, device, event, timer)
    }
}

internal fun usbRestoreReport(number: Int, results: IntArray): String {
    val (before, connect, after) = results
    val action = when {
        before != 0 -> "not needed"
        connect < 0 -> "errno=" + -connect
        else -> "OK"
    }
    val driver = when {
        after == 1 -> "snd-usb-audio verified"
        after == 0 -> "unbound"
        else -> "errno=" + -after
    }
    val report = "Restore IF $number · USBDEVFS_CONNECT $action · GETDRIVER $driver"
    check(after == 1) { report }
    return report
}

/** All operations are synchronous on the session worker. Only Android closes the FD. */
internal class UsbProbeConnection(
    private val connection: UsbDeviceConnection,
    private val expected: ByteArray,
    private val monitor: UsbFdMonitor,
    private val trace: UsbConnectionTrace? = null,
    private val closeReason: () -> String = { "probe cycle" },
) : UsbProbePort {
    private val fd get() = connection.fileDescriptor

    override fun verifyDevice() {
        check(fd >= 0 && expected.contentEquals(connection.rawDescriptors)) { "Device descriptors changed · probe again" }
        monitor.observeOpen(fd)
    }

    override fun speed(): String {
        val measurement = UsbSpeedMeasurement.read(connection)
        return "USB speed ${measurement.speed.label} · ${measurement.diagnostic}"
    }

    private fun checked(status: Int, action: String, number: Int) {
        check(status >= 0) { "$action IF $number · errno=${-status} (${Os.strerror(-status)})" }
    }

    override fun hasAudioDriver(number: Int): Boolean {
        val status = NativeEngine.usbAudioDriver(fd, number)
        checked(status, "GETDRIVER", number)
        return status == 1
    }

    override fun claim(number: Int, detachAudio: Boolean) {
        checked(NativeEngine.usbClaimAudio(fd, number, detachAudio), "Claim", number)
    }

    override fun read(request: UsbControlRead): ByteArray = with(request) {
        val data = ByteArray(length)
        val received = connection.controlTransfer(type, this.request, value, index, data, length, 500)
        check(received == length) {
            "USB IN 0x${type.toString(16)}/0x${this.request.toString(16)} value=0x${value.toString(16)} " +
                "index=0x${index.toString(16)} returned $received, expected $length"
        }
        data
    }

    override fun release(number: Int) = checked(NativeEngine.usbReleaseAudio(fd, number), "Release", number)
    override fun restore(number: Int) { restoreWithReport(number) }
    override fun restoreWithReport(number: Int) = usbRestoreReport(number, NativeEngine.usbRestoreAudio(fd, number))
    override fun close() = connection.closeWithTrace(trace, closeReason())
}
