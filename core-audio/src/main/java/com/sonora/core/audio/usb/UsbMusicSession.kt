package com.sonora.core.audio.usb

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.util.concurrent.CancellationException

/** Android failed to open a DAC whose attachment and permission were both rechecked. */
internal class UsbOpenFailedException(cause: Throwable? = null) :
    IllegalStateException("USB openDevice failed", cause)

internal class UsbCleanupException(cause: Throwable) : IllegalStateException(cause.message, cause)

internal fun <D : Any, C : Any> openUsbMusicDevice(checkedDevice: () -> D, openDevice: (D) -> C?): Pair<D, C> {
    val device = checkedDevice()
    val cause = try {
        openDevice(device)?.let { return device to it }
        null
    } catch (e: SecurityException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        e
    }
    // Permission may have been revoked or a detach broadcast may still be pending.
    // Distinguish those from a transient failure of Android's openDevice call.
    checkedDevice()
    throw UsbOpenFailedException(cause)
}

/** UAC1 sampling frequency on the selected OUT endpoint, separate from FU controls. */
internal class UsbMusicRateSet(choice: UsbRateChoice) {
    val type = 0x22
    val request = 0x01
    val value = 0x0100
    val index = choice.stream.endpointAddress
    val payload = ByteArray(3) { (choice.rateHz ushr (8 * it)).toByte() }
}

internal interface UsbMusicPort : UsbProbePort {
    val fd: Int
    fun measure(): UsbSpeedMeasurement
    fun selectAlt(number: Int, alt: Int)
    fun writeRate(rate: UsbMusicRateSet): Int
    fun readFeature(request: UsbControlRead): ByteArray = read(request)
    fun writeFeature(data: UsbVolumeControls.Set): Int
    fun recordClose(reason: String, cleanupFailed: Boolean)
}

private class UsbMusicConnection(
    private val connection: UsbDeviceConnection,
    private val device: UsbDevice,
    expected: ByteArray,
    monitor: UsbFdMonitor,
    private val trace: UsbConnectionTrace,
) : UsbMusicPort, UsbProbePort by UsbProbeConnection(connection, expected, monitor) {
    override val fd get() = connection.fileDescriptor
    override fun measure() = UsbSpeedMeasurement.read(connection)
    override fun recordClose(reason: String, cleanupFailed: Boolean) = trace.closed(reason, cleanupFailed)

    override fun selectAlt(number: Int, alt: Int) {
        val setting = (0 until device.interfaceCount).map(device::getInterface).singleOrNull {
            it.id == number && it.alternateSetting == alt && it.interfaceClass == 1 &&
                it.interfaceSubclass == 2 && it.interfaceProtocol == 0
        } ?: error("Missing UAC1 AS IF $number alt=$alt")
        check(connection.setInterface(setting)) { "SET_INTERFACE IF $number alt=$alt failed" }
    }

    // Short per-transfer deadline for control work during playback and shutdown.
    override fun readFeature(request: UsbControlRead): ByteArray = with(request) {
        val data = ByteArray(length)
        check(connection.controlTransfer(type, this.request, value, index, data, length, 100) == length)
        data
    }

    override fun writeFeature(data: UsbVolumeControls.Set): Int = with(data) {
        connection.controlTransfer(type, request, value, index, payload, payload.size, 100)
    }

    override fun writeRate(rate: UsbMusicRateSet): Int = with(rate) {
        connection.controlTransfer(type, request, value, index, payload, payload.size, 500)
    }
}

/** One worker owns the connection. Native playback borrows [fd] only until it has drained its URBs. */
internal class UsbMusicSession private constructor(
    private val port: UsbMusicPort,
    private val log: StringBuilder,
    private val detached: () -> Boolean,
) : Closeable {
    private val probe = UsbProbeSession(port, returnToAndroid = true)
    private var releaseSummary = ""
    private var selectedInterface: Int? = null
    @Volatile private var closed = false
    @Volatile private var terminateControls = false
    private lateinit var controls: UsbVolumeController
    val volume: UsbVolumeState get() = controls.state

    fun endControls() { terminateControls = true }

    private fun requireOpen() {
        check(!closed) { "USB session is closed" }
        if (terminateControls) throw CancellationException("USB volume controls stopped")
        check(!detached()) { "USB device detached" }
    }

    fun changeVolume(step: Int): UsbVolumeState {
        requireOpen()
        return controls.change(step)
    }

    fun refreshVolume(): UsbVolumeState {
        requireOpen()
        return controls.refresh()
    }

    @Volatile var closeReason: String = "setup interrupted"
    val fd: Int get() {
        check(!closed) { "USB session is closed" }
        return port.fd
    }

    companion object {
        fun open(
            context: Context, info: UsbAudioDeviceInfo, choice: UsbRateChoice, monitor: UsbFdMonitor,
            log: StringBuilder, hardwareRequested: Boolean = false,
            checkAttached: () -> Unit, detached: () -> Boolean,
        ): UsbMusicSession = open(info, choice, log, hardwareRequested, checkAttached, detached) {
            val raw = (info.read as? UsbDescriptorRead.Ready)?.bytes?.copyOf() ?: error("Probe USB descriptors first")
            check(UsbAudioDescriptorParser.parse(raw) == info.descriptors) { "USB descriptor snapshot changed" }
            val usb = checkNotNull(context.getSystemService(UsbManager::class.java)) { "USB host unavailable" }
            val (device, connection) = openUsbMusicDevice(checkedDevice = {
                val current = usb.deviceList.values.singleOrNull { it.deviceId == info.deviceId }
                    ?: error("USB device detached")
                check(current.vendorId == info.vendorId && current.productId == info.productId) { "USB identity changed" }
                check(usb.hasPermission(current)) { "USB permission lost" }
                checkAttached()
                check(!detached()) { "USB device detached" }
                current
            }, openDevice = usb::openDevice)
            val trace = UsbConnectionTrace("music", connection, info.attachmentId, DirectUsbRuntime.status.value.sessionId)
            UsbMusicConnection(connection, device, raw, monitor, trace)
        }

        /** Keep descriptor policy and cleanup identical for Android and injected transports. */
        internal fun open(
            info: UsbAudioDeviceInfo, choice: UsbRateChoice, log: StringBuilder,
            hardwareRequested: Boolean = false, checkAttached: () -> Unit, detached: () -> Boolean,
            openPort: () -> UsbMusicPort,
        ): UsbMusicSession {
            fun guard() {
                checkAttached()
                check(!detached()) { "USB device detached" }
            }
            guard()
            require(UsbRatePlan.choose(info, choice.rateHz, choice.format.bitResolution) == choice) { "Unsupported USB rate or format" }
            val original = if (info.vendorId == 0x001F && info.productId == 0x0B21) {
                UsbToneSetup.validate(info)
            } else UsbProbeTarget.select(info.descriptors, choice.stream)
            val target = choice.quirk?.target(original) ?: original
            log.appendLine("REPORTED · USB quirk · " + (choice.quirk?.evidence ?: "none"))
            require(target.stream == choice.stream && target.readEndpoint) { "Expected UAC1 playback rate control" }
            // Never take a HID interface from usbhid, even with a conflicting alt descriptor.
            require(info.descriptors.interfaces.none {
                it.interfaceClass != 1 && (it.number == target.stream.interfaceNumber ||
                    (target.needsControl && it.number == target.control))
            }) { "USB playback cannot claim non-audio interfaces" }
            val session = UsbMusicSession(openPort(), log, detached)
            try {
                session.prepare(info.speed, target, choice, hardwareRequested, ::guard)
                return session
            } catch (failure: Throwable) {
                session.closeReason = "setup failed (${failure.javaClass.simpleName})"
                try { session.close() } catch (cleanup: Throwable) { failure.addSuppressed(cleanup) }
                throw failure
            }
        }
    }

    private fun prepare(
        speed: UsbSpeed, target: UsbProbeTarget, choice: UsbRateChoice,
        hardwareRequested: Boolean, guard: () -> Unit,
    ) {
        log.appendLine("REPORTED · stage=claim")
        probe.claim(target, guard, log)
        val stream = target.stream
        val numbers = if (target.needsControl) "${target.control}/${stream.interfaceNumber}" else stream.interfaceNumber.toString()
        releaseSummary = "Released IF $numbers · "
        log.appendLine("REPORTED · stage=speed")
        val measured = port.measure()
        log.appendLine("USB speed ${measured.speed.label} · ${measured.diagnostic}")
        check(measured.speed == speed) { "USB speed changed since probe" }
        guard()
        // A failed SET_INTERFACE can still have changed the alt. Arm cleanup before issuing it.
        selectedInterface = stream.interfaceNumber
        log.appendLine("REPORTED · stage=selectAlt")
        port.selectAlt(stream.interfaceNumber, stream.altSetting)
        log.appendLine("IF ${stream.interfaceNumber} alt=${stream.altSetting}")
        guard()
        // The opening guard belongs to this request only. Foreground refresh must never
        // invalidate a live lease. endControls() takes over once native playback starts.
        var setupGuard: (() -> Unit)? = guard
        controls = UsbVolumeController(port, target, hardwareRequested) {
            requireOpen()
            setupGuard?.invoke()
        }
        log.appendLine("REPORTED · stage=volume-init")
        controls.initialize()
        guard()
        val rate = UsbMusicRateSet(choice)
        log.appendLine("REPORTED · stage=rate-set")
        val written = port.writeRate(rate)
        val label = "EP 0x${rate.index.toString(16).padStart(2, '0')} SET_CUR ${choice.rateHz} Hz"
        check(written == 3) { "$label returned $written/3 bytes" }
        log.appendLine("$label · OK")
        choice.quirk?.settleMs?.takeIf { it > 0 }?.let { ms ->
            guard()
            Thread.sleep(ms) // Bounded setup only. No URB worker exists yet.
        }
        fun read(request: UsbControlRead): ByteArray {
            guard()
            return port.read(request)
        }
        log.appendLine("REPORTED · stage=rate-get")
        val confirmed = read(UsbControlQueries.uac1Current(rate.index))
        log.appendLine("VERIFIED · " + UsbControlQueries.uac1Rate(rate.index) { confirmed })
        check(confirmed.contentEquals(rate.payload)) { "GET_CUR did not confirm ${choice.rateHz} Hz" }
        guard()
        log.appendLine("REPORTED · stage=volume-readback")
        controls.verifyAfterRate()
        setupGuard = null
        log.appendLine("REPORTED · Startup volume · ${volume.mode} · HW ${volume.hardwareDb ?: "UNAVAILABLE"} dB · SW ${volume.softwareDb} dB")
        guard()
    }

    override fun close() {
        if (closed) return
        endControls()
        closed = true
        try {
            probe.use {
                selectedInterface?.let { number ->
                    if (detached()) log.appendLine("Detached · IF $number alt=0 unavailable")
                    else {
                        port.selectAlt(number, 0)
                        log.appendLine("IF $number alt=0 restored")
                    }
                }
            }
            log.appendLine("${releaseSummary}USB cleanup complete · FD closed")
        } catch (e: Exception) {
            log.appendLine("USB cleanup failed · ${e.message}")
            port.recordClose(closeReason, cleanupFailed = true)
            throw UsbCleanupException(e)
        }
        port.recordClose(closeReason, cleanupFailed = false)
    }
}
