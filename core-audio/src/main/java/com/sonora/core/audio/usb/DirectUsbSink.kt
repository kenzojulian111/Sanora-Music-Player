package com.sonora.core.audio.usb

import android.content.Context
import android.hardware.usb.UsbManager
import com.sonora.core.audio.ClientStreamInfo
import com.sonora.core.audio.NativeEngine
import com.sonora.core.audio.SourceStreamInfo
import java.io.Closeable
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A single USB lease covers setup, the transfer thread, alt 0, restore and FD close. */
internal class DirectUsbSink private constructor(
    private val id: Long,
    private val info: UsbAudioDeviceInfo,
    private val source: SourceStreamInfo,
    private val choice: UsbRateChoice,
    private val monitor: UsbFdMonitor,
) : Closeable {
    private val done = CountDownLatch(1)
    private val log = StringBuilder()
    private val before = count()
    private var latest = before
    private var lastSample = 0L
    private var setup = ""
    private var closed = false
    @Volatile private var transportError: String? = null
    private lateinit var session: UsbMusicSession
    private val format = requireNotNull(UsbPcmFormat.from(choice.format))
    val gainDb get() = DirectUsbRuntime.status.value.gainDb
    val client = ClientStreamInfo(
        backend = DIRECT_USB_BACKEND, requestedRate = choice.rateHz, actualRate = choice.rateHz,
        requestedEncoding = "I${format.bitResolution}", actualEncoding = "I${format.bitResolution}",
        channels = 2, requestedChannels = 2, sharingMode = "Exclusive", streamState = "Started",
    )
    var xruns = 0
        private set

    companion object {
        /** Called before Android plan negotiation, including manual and cached plans. */
        fun start(context: Context, source: SourceStreamInfo, replayGain: Double, current: () -> Boolean): DirectUsbSink? {
            val manager = UsbAudioRuntime.manager ?: return null
            val (device, selected) = DirectUsbRuntime.select(manager, source) ?: return null
            val lock = UsbAudioRouteManager.openReleaseLock
            if (!lock.tryLock()) throw UsbOutputBlocked("USB busy · wait for the current session to close")
            var handedOff = false
            var lease: Long? = null
            var sink: DirectUsbSink? = null
            try {
                val id = DirectUsbRuntime.begin(device)
                lease = id
                val usb = context.getSystemService(UsbManager::class.java) ?: error("USB host unavailable")
                val path = usb.deviceList.values.single { it.deviceId == device.deviceId }.deviceName
                val output = DirectUsbSink(id, device, source, selected, UsbFdMonitor(path))
                sink = output
                output.prepare(context, replayGain) {
                    if (!current() || !DirectUsbRuntime.running(id)) throw CancellationException("USB open cancelled")
                    check(DirectUsbRuntime.target(manager) === device) { "USB target changed" }
                }
                handedOff = true
                return output
            } catch (e: Exception) {
                val cancelled = e is CancellationException
                if (lease != null) {
                    NativeEngine.usbMusicFinish(lease)
                    DirectUsbRuntime.finish(lease, "U7 · USB open stopped · ${e.message}\n${sink?.log?.toString().orEmpty()}", !cancelled)
                }
                if (cancelled || !current()) throw CancellationException("Output superseded")
                throw UsbOutputBlocked(e.message ?: "Direct USB open failed", reported = lease != null)
            } finally {
                if (!handedOff) lock.unlock()
            }
        }
    }

    private fun prepare(context: Context, replayGain: Double, guard: () -> Unit) {
        session = UsbMusicSession.open(context, info, choice, monitor, log, guard) { DirectUsbRuntime.isRemoved(id) }
        var resumed = false
        try {
            val stream = choice.stream
            check(NativeEngine.usbMusicPrepare(id, stream.endpointAddress, info.speed == UsbSpeed.HIGH,
                stream.interval, stream.maxPacketSize, choice.rateHz, format.subslotSize, format.bitResolution,
                replayGain)) { "USB render configuration rejected" }
            guard()
            setup = log.toString()
            val worker = Thread({ transfer() }, "Sonora-DirectUSB")
            check(NativeEngine.nativeResume() == 0) { "Decoder resume failed" }
            resumed = true
            worker.start()
        } catch (failure: Throwable) {
            if (resumed) NativeEngine.nativePause()
            try { session.close() } catch (e: Exception) { failure.addSuppressed(e) }
            throw failure
        }
    }

    private fun transfer() {
        var failure: String? = null
        try {
            session.use {
                val rc = NativeEngine.usbMusicRun(id, it.fd)
                if (rc != 0) failure = "USB ISO OUT errno=${-rc}"
            }
        } catch (e: Exception) {
            failure = listOfNotNull(failure, e.message ?: e.javaClass.simpleName).joinToString(" · ")
        } finally {
            try {
                val report = report(NativeEngine.usbToneStats(), count(), log.toString(), true, failure)
                DirectUsbRuntime.finish(id, report, failure != null)
                transportError = failure
            } finally {
                UsbAudioRouteManager.openReleaseLock.unlock()
                done.countDown()
            }
        }
    }

    private fun count() = runCatching { monitor.count() }.getOrNull()

    fun poll() {
        transportError?.let { error ->
            if (DirectUsbRuntime.requiresDirect && !DirectUsbRuntime.isRemoved(id)) {
                throw UsbOutputBlocked(error, reported = true)
            }
        }
        if (!DirectUsbRuntime.running(id) || done.count == 0L) return
        val now = System.nanoTime()
        if (now - lastSample >= 750_000_000L || lastSample == 0L) {
            latest = count()
            lastSample = now
        }
        val stats = NativeEngine.usbToneStats()
        xruns = stats[5]
        DirectUsbRuntime.update(id, report(stats, latest, setup, false, null))
    }

    private fun report(s: IntArray, fd: UsbFdCount?, controls: String, finished: Boolean, failure: String?) = buildString {
        val cadence = (if (info.speed == UsbSpeed.FULL) 1000 else 8000) shr (choice.stream.interval - 1)
        val bytes = 2 * format.subslotSize
        val low = choice.rateHz / cadence * bytes
        val high = (choice.rateHz + cadence - 1) / cadence * bytes
        val packet = if (low == high) low.toString() else "$low–$high"
        val reduced = (source.bitsPerSample ?: 0) > format.bitResolution
        val phase = when {
            DirectUsbRuntime.isRemoved(id) -> "Detached"
            failure != null -> "Transport failed"
            finished -> "Closed"
            else -> "Streaming"
        }
        appendLine("U7 · Transport: Direct USB UAC 1.0 · $phase")
        append("Source ${source.sampleRate} Hz/${source.bitsPerSample}-bit → USB Out ${choice.rateHz} Hz/$format")
        if (reduced) append(" (DAC bit depth limit)")
        appendLine(" · stereo · $packet B/pkt")
        appendLine("Mixer bypass · usbfs · SRC OFF · SW $gainDb dB · ramp 20 ms · bit-perfect OFF")
        appendLine("URB submitted ${s[1]} · completed ${s[2]} · errors ${s[3]} · cancelled ${s[4]}")
        appendLine("${if (finished) "Unreaped at close" else "In flight"} ${s[7]} · XRuns ${s[5]} · underruns ${s[6]}")
        appendLine("Process FD ${before?.total ?: "?"} → ${fd?.total ?: "?"} · USB FD ${before?.device ?: "?"} → ${fd?.device ?: "?"}")
        if (before != null && fd != null) appendLine(before.auxiliaryDelta(fd))
        if (s[8] != 0) appendLine(if (s[8] > 0) "SCHED_FIFO OK" else "SCHED_FIFO errno=${-s[8]} · nice -19 ${if (s[9] > 0) "OK" else "errno=${-s[9]}"}")
        if (s[10] < 0) appendLine("DISCARDURB errno=${-s[10]}")
        appendLine("Feature Unit read-only")
        append(controls)
        if (failure != null) appendLine(failure)
    }.trimEnd()

    override fun close() {
        if (closed) return
        closed = true
        DirectUsbRuntime.stop(id)
        try {
            if (!done.await(750, TimeUnit.MILLISECONDS)) {
                DirectUsbRuntime.stop(id, abort = true)
                if (!done.await(500, TimeUnit.MILLISECONDS)) DirectUsbRuntime.timedOut(id)
            }
        } catch (_: InterruptedException) {
            DirectUsbRuntime.stop(id, abort = true)
            DirectUsbRuntime.timedOut(id)
            Thread.currentThread().interrupt()
        } finally {
            // Revokes the renderer, even if a kernel driver stalled during release.
            // Only the worker may close its FD and relinquish the USB pool.
            NativeEngine.usbMusicFinish(id)
        }
    }
}
