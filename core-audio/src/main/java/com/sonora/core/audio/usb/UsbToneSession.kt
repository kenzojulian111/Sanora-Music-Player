package com.sonora.core.audio.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import com.sonora.core.audio.NativeEngine
import java.io.Closeable

/** U4 extends the silent diagnostic port with exactly one class write and a fixed test signal. */
internal interface UsbTonePort : UsbProbePort {
    fun measure(): UsbSpeedMeasurement
    fun selectAlt(alt: Int)
    fun writeRate(request: UsbRateWrite): Int
    fun stream(gainDb: Int): Int
}

internal class UsbToneConnection(
    private val connection: UsbDeviceConnection,
    private val device: UsbDevice,
    expected: ByteArray,
    monitor: UsbFdMonitor,
    trace: UsbConnectionTrace,
    closeReason: () -> String,
) : UsbTonePort, UsbProbePort by UsbProbeConnection(connection, expected, monitor, trace, closeReason) {
    override fun measure() = UsbSpeedMeasurement.read(connection)

    override fun selectAlt(alt: Int) {
        val setting = (0 until device.interfaceCount).map(device::getInterface).singleOrNull {
            it.id == 1 && it.alternateSetting == alt && it.interfaceClass == 1 && it.interfaceSubclass == 2
        } ?: error("Missing IF 1 alt=$alt")
        check(connection.setInterface(setting)) { "USB SET_INTERFACE IF 1 alt=$alt failed" }
    }

    override fun writeRate(request: UsbRateWrite): Int = with(request) {
        val data = payload
        connection.controlTransfer(type, this.request, value, index, data, data.size, 500)
    }

    override fun stream(gainDb: Int) = NativeEngine.usbToneRun(connection.fileDescriptor, gainDb)
}

/** One worker owns all transfers. A concurrent Stop only signals, it never closes the connection. */
internal object UsbToneSession {
    fun run(
        port: UsbTonePort,
        target: UsbProbeTarget,
        gainDb: Int,
        checkRunning: () -> Unit,
        detached: () -> Boolean,
        log: StringBuilder,
        started: (String) -> Unit = {},
    ) {
        UsbProbeSession(port).use { session ->
            require(gainDb == -40 || gainDb == -35 || gainDb == -30) { "Unsupported U4 gain" }
            session.claim(target, checkRunning, log)
            val speed = port.measure()
            log.appendLine("USB speed ${speed.speed.label} · ${speed.diagnostic}")
            check(speed.speed == UsbSpeed.FULL) { "Full-Speed required" }
            checkRunning()
            // Even a failing SET_INTERFACE may have changed the alternate setting.
            // use preserves both the original error and any cleanup failure.
            Closeable {
                if (!detached()) {
                    port.selectAlt(0)
                    log.appendLine("IF 1 alt=0 restored")
                } else log.appendLine("Detached · IF 1 alt=0 unavailable")
            }.use {
                port.selectAlt(1)
                log.appendLine("IF 1 alt=1")
                UsbToneSetup.configure(
                    read = { checkRunning(); port.read(it) },
                    writeRate = { checkRunning(); port.writeRate(it) },
                    report = log,
                )
                checkRunning()
                started(log.toString())
                val rc = port.stream(gainDb)
                check(rc == 0) { "ISO OUT failed · errno=${-rc}" }
            }
        }
        log.appendLine("Released IF 0/1 · cleanup complete · FD closed")
    }
}
