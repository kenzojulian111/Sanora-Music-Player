package com.sonora.core.audio.usb

import android.content.Context
import android.hardware.usb.UsbManager
import android.util.Log
import com.sonora.core.audio.ClientStreamInfo
import com.sonora.core.audio.NativeEngine
import com.sonora.core.audio.SourceStreamInfo
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal fun isoProgress(submitted: Int, completed: Int) = submitted > 0 && completed > 0

/** Hash binary descriptors only. No string descriptor, serial number, FD or device path. */
internal fun UsbAudioDeviceInfo.describeOutput(stream: UsbAudioStream): String {
    val ready = read as? UsbDescriptorRead.Ready ?: return "UNAVAILABLE · USB descriptors"
    val raw = ready.bytes
    val identity = String.format(Locale.ROOT, "%04X:%04X", vendorId, productId)
    val revision = if (raw.size >= 18 && raw[0].toInt() == 18 && raw[1].toInt() == 1)
        String.format(Locale.ROOT, "0x%02X%02X", raw[13], raw[12]) else "UNAVAILABLE"
    val fingerprint = ready.fingerprint.take(16)
    val sync = listOf("None", "Async", "Adaptive", "Sync").getOrNull(stream.synchronization) ?: "UNAVAILABLE"
    return "REPORTED · $identity · bcdDevice=$revision · $uacLabel · descriptors SHA256/64=$fingerprint\n" +
        "REPORTED · IF ${stream.interfaceNumber} alt=${stream.altSetting} · EP 0x" +
        stream.endpointAddress.toString(16).padStart(2, '0') + " · $sync · bInterval=${stream.interval} · wMaxPacketSize=${stream.maxPacketSize}"
}

/** A single USB lease covers setup, the transfer thread, alt 0, restore and FD close. */
internal class DirectUsbSink private constructor(
    private val id: Long,
    private val info: UsbAudioDeviceInfo,
    private val source: SourceStreamInfo,
    private val choice: UsbRateChoice,
    private val monitor: UsbFdMonitor,
    private val exactRequested: Boolean,
) : Closeable {
    private val done = CountDownLatch(1)
    private val log = StringBuilder()
    private val before = count()
    private var latest = before
    private var lastSample = 0L
    private var setup = ""
    private var closed = false
    @Volatile private var transportError: String? = null
    @Volatile private var stopReason = "end-of-stream"
    @Volatile private var expired = false
    val expiredAtEof get() = done.count == 0L && expired && transportError == null
    private var returnedAt = 0L
    private var lastRecoveries = 0
    private var loggedStreaming = false
    private lateinit var session: UsbMusicSession
    private val format = requireNotNull(UsbPcmFormat.from(choice.format))
    private lateinit var volumeWorker: UsbVolumeWorker
    val gainDb get() = DirectUsbRuntime.status.value.volume.let { if (it.muted) -1000.0 else it.softwareDb }
    private val descriptor = info.describeOutput(choice.stream)
    private val started = ClientStreamInfo(
        backend = DIRECT_USB_BACKEND, requestedRate = choice.rateHz, actualRate = choice.rateHz,
        requestedEncoding = "I${format.bitResolution}", actualEncoding = "I${format.bitResolution}",
        channels = 2, requestedChannels = 2, sharingMode = "Exclusive", streamState = "Started",
    )
    private val opening = started.copy(streamState = "Opening")
    private val ended = started.copy(streamState = "Closed")
    val client: ClientStreamInfo get() {
        val status = DirectUsbRuntime.status.value
        return when {
            status.sessionId != id || !status.busy || closed -> ended
            status.active -> started
            else -> opening
        }
    }
    var xruns = 0
        private set

    companion object {
        /** Called before Android plan negotiation, including manual and cached plans. */
        fun start(context: Context, source: SourceStreamInfo, replayGain: Double, exactRequested: Boolean, current: () -> Boolean): DirectUsbSink? {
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
                val path = usb.deviceList.values.singleOrNull { it.deviceId == device.deviceId }?.deviceName
                    ?: error("USB device detached")
                val output = DirectUsbSink(id, device, source, selected, UsbFdMonitor(path), exactRequested)
                sink = output
                output.prepare(context, replayGain) {
                    if (!current() || !DirectUsbRuntime.running(id)) throw CancellationException("USB open cancelled")
                    check(DirectUsbRuntime.target(manager) === device) { "USB target changed" }
                }
                handedOff = true
                return output
            } catch (e: Exception) {
                val cancelled = e is CancellationException
                val permission = e is SecurityException || e.message == "USB permission lost"
                val fault = when {
                    cancelled || permission -> null
                    e is UsbOpenFailedException -> UsbTransportFailure.open
                    e.message == "USB device detached" || e.message == "USB identity changed" -> UsbTransportFailure.native(19)
                    e is UsbCleanupException || e.suppressed.any { it is UsbCleanupException } -> UsbTransportFailure.cleanup
                    else -> UsbTransportFailure.setup
                }
                val message = lease?.let {
                    NativeEngine.usbMusicFinish(it)
                    Log.i("SonoraUSB", "session=$it stage=open reason=${e.javaClass.simpleName} isForeground=${DirectUsbRuntime.isForeground}")
                    val report = buildString {
                        appendLine("REPORTED · Direct USB · session=$it · stage=open · ${e.javaClass.simpleName} · ${e.message}")
                        append(sink?.log?.toString().orEmpty())
                        e.suppressed.filterIsInstance<UsbCleanupException>().forEach { error ->
                            appendLine("REPORTED · stage=cleanup · ${error.message}")
                        }
                        append("REPORTED · Android fallback disabled during Direct USB initialization")
                    }
                    DirectUsbRuntime.finish(it, report, fault)
                }
                if (cancelled || !current()) throw CancellationException("Output superseded")
                throw UsbOutputBlocked(message ?: if (permission) "Grant USB permission in Audio Pipeline → Raw"
                    else "USB busy · wait for the current session to close", reported = lease != null)
            } finally {
                if (!handedOff) lock.unlock()
            }
        }
    }

    private fun prepare(context: Context, replayGain: Double, guard: () -> Unit) {
        log.appendLine(descriptor)
        log.appendLine("REPORTED · stage=openDevice · requested ${choice.rateHz} Hz/$format")
        session = UsbMusicSession.open(context, info, choice, monitor, log,
            DirectUsbRuntime.status.value.hardwareRequested, guard) { DirectUsbRuntime.isRemoved(id) }
        var resumed = false
        try {
            val stream = choice.stream
            log.appendLine("REPORTED · stage=usbMusicPrepare")
            check(NativeEngine.usbMusicPrepare(id, stream.endpointAddress, info.speed == UsbSpeed.HIGH,
                stream.interval, stream.maxPacketSize, choice.rateHz, format.subslotSize, format.bitResolution,
                exactRequested, replayGain, session.volume.trim(), stream.feedbackEndpointAddress, choice.feedbackBytes,
                stream.feedbackInterval, stream.feedbackRefresh)) { "USB render configuration rejected" }
            guard()
            setup = log.toString()
            val worker = Thread({ transfer() }, "Sonora-DirectUSB")
            check(NativeEngine.nativeResume() == 0) { "Decoder resume failed" }
            resumed = true
            volumeWorker = UsbVolumeWorker(id, session)
            DirectUsbRuntime.linkVolume(id, volumeWorker, session.volume)
            worker.start()
        } catch (failure: Throwable) {
            if (::volumeWorker.isInitialized) volumeWorker.close()
            if (resumed) NativeEngine.nativePause()
            try { session.close() } catch (e: Exception) { failure.addSuppressed(e) }
            throw failure
        }
    }

    private fun transfer() {
        var fault: UsbTransportFailure? = null
        try {
            session.use {
                val rc = try { NativeEngine.usbMusicRun(id, it.fd) } finally { volumeWorker.close() }
                returnedAt = System.nanoTime()
                val stats = NativeEngine.usbToneStats()
                fault = usbMusicFailure(rc, stats[11])
                it.closeReason = when {
                    DirectUsbRuntime.isRemoved(id) -> "detach"
                    rc != 0 && fault == null -> {
                        expired = stopReason == "end-of-stream"
                        log.appendLine("USB stop drain timeout (errno=110) · $stopReason")
                        "stop drain timeout"
                    }
                    rc != 0 -> "native-return($rc)"
                    else -> stopReason
                }
                // Capture the native result before alt=0, release and UsbDeviceConnection.close().
                val diagnostic = usbTransferDiagnostic(stats, DirectUsbRuntime.isForeground)
                Log.i("SonoraUSB", "session=$id fd=${it.fd} nativeReturn=$rc $diagnostic closeReason=${it.closeReason}")
            }
        } catch (e: Exception) {
            if (e is UsbCleanupException) fault = UsbTransportFailure.cleanup
            else if (fault == null) fault = UsbTransportFailure.setup
            log.appendLine("Worker · ${e.javaClass.simpleName} · ${e.message}")
        } finally {
            try {
                val stats = NativeEngine.usbToneStats()
                val report = report(stats, count(), log.toString(), true, fault?.summary, frameClock(stats))
                transportError = DirectUsbRuntime.finish(id, report, fault, stats[0])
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
                val delay = if (returnedAt != 0L) (System.nanoTime() - returnedAt) / 1_000_000L else -1
                Log.i("SonoraUSB", "session=$id stage=publish sinceNativeReturnMs=$delay $error")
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
        if ((!loggedStreaming && stats[2] > 0) || stats[13] != lastRecoveries) {
            loggedStreaming = true
            lastRecoveries = stats[13]
            val diagnostic = usbTransferDiagnostic(stats, DirectUsbRuntime.isForeground)
            Log.i("SonoraUSB", "session=$id streaming completed=${stats[2]} $diagnostic")
        }
        val clock = frameClock(stats)
        DirectUsbRuntime.update(id, report(stats, latest, setup, false, null, clock), isoProgress(stats[1], stats[2]),
            usbOverview(choice, stats, clock))
    }

    private fun frameClock(stats: IntArray) = UsbFrameClock.read(id, stats, NativeEngine.usbMusicPosition(id), choice.rateHz)

    private fun report(s: IntArray, fd: UsbFdCount?, controls: String, finished: Boolean, failure: String?,
                       clock: UsbFrameClock?) = buildString {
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
            !isoProgress(s[1], s[2]) -> "Opening"
            else -> "User-space USB transport active"
        }
        val confidence = if (phase == "Opening") "REPORTED" else "VERIFIED"
        appendLine("$confidence · Direct USB · session=$id · $phase")
        append("REPORTED · Source ${source.sampleRate} Hz/${source.bitsPerSample ?: "UNAVAILABLE"}-bit → USB Out ${choice.rateHz} Hz/$format")
        if (reduced) append(" (DAC bit depth limit)")
        appendLine(" · stereo")
        appendLine("ESTIMATED · $packet B/pkt nominal · USB queue ${s[34]} × ${s[35]} ms = ${s[34] * s[35]} ms capacity")
        appendLine(usbFeedbackReport(choice.stream, s, choice.feedbackBytes))
        appendLine("REPORTED · usbfs · SRC OFF · ramp 20 ms")
        appendLine(clock?.report() ?: "UNAVAILABLE · USB frame counters")
        appendLine(usbPayloadEvidence(exactRequested, source.channels, reduced, clock?.exactPacket))
        appendLine("UNAVAILABLE · AudioFlinger observation and DAC electrical output")
        appendLine("VERIFIED · usbfs counters and process diagnostics")
        appendLine("URB submitted ${s[1]} · completed ${s[2]} · errors ${s[3]} · cancelled ${s[4]}")
        appendLine("${if (finished) "Unreaped at close" else "In flight"} ${s[7]} · XRuns ${s[5]} · underruns ${s[6]}")
        appendLine("Process FD ${before?.total ?: "UNAVAILABLE"} → ${fd?.total ?: "UNAVAILABLE"} · USB FD ${before?.device ?: "UNAVAILABLE"} → ${fd?.device ?: "UNAVAILABLE"}")
        if (before != null && fd != null) appendLine(before.auxiliaryDelta(fd))
        if (s[8] != 0) appendLine(if (s[8] > 0) "SCHED_FIFO OK" else "SCHED_FIFO errno=${-s[8]} · nice -19 ${if (s[9] > 0) "OK" else "errno=${-s[9]}"}")
        if (s[10] < 0) appendLine("DISCARDURB errno=${-s[10]}")
        fun time(value: Int) = if (value < 0) "UNAVAILABLE" else "+$value ms"
        appendLine("Last successful submit " + time(s[16]) + " · completion " + time(s[17]) + " since queue start")
        appendLine(usbTransferDiagnostic(s, DirectUsbRuntime.isForeground))
        appendLine(DirectUsbRuntime.status.value.volume.report())
        appendLine("REPORTED · setup and cleanup trace (kernel / Android)")
        append(controls)
    }.trimEnd()

    override fun close() = close("engine-release")

    fun close(reason: String) {
        if (closed) return
        closed = true
        stopReason = reason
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
