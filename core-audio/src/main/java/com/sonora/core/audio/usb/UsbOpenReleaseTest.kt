package com.sonora.core.audio.usb

import java.io.Closeable
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** Only a descriptor-linked playback path may acquire an interface. Never guess the FU or clock. */
internal data class UsbProbeTarget(
    val stream: UsbAudioStream,
    val control: Int,
    val feature: UsbAudioFeatureUnit?,
    val clock: Int?,
) {
    val needsControl get() = feature != null || clock != null
    val readEndpoint get() = clock == null && ((stream.classEndpoint?.attributes ?: 0) and 1) != 0

    companion object {
        fun select(d: UsbAudioDescriptorSet, selected: UsbAudioStream? = null): UsbProbeTarget {
            require(d.device?.configurationCount == 1 && d.configurations.size == 1) { "Expected one USB configuration" }
            val ac = requireNotNull(d.control) { "Missing AudioControl descriptor" }
            require(ac.interfaceNumber >= 0 && ac.bcdADC == ac.version && ac.version in listOf(0x0100, 0x0200)) {
                "Requires an unambiguous UAC1 or UAC2 AudioControl interface"
            }
            val stream = d.playbackStreams.firstOrNull { s ->
                (selected == null || s == selected) && s.altSetting > 0 &&
                    s.endpointAddress in 1..15 && (d.isUac2 || s.formatTag == 1) &&
                    s.interfaceNumber != ac.interfaceNumber && d.interfaces.any {
                        it.number == s.interfaceNumber && it.alternateSetting == s.altSetting &&
                            it.interfaceClass == 1 && it.subclass == 2
                    }
            } ?: error("No PCM AudioStreaming OUT interface")
            val input = ac.terminals.singleOrNull { it.id == stream.terminalLink && it.id > 0 &&
                it.direction == UsbAudioTerminal.Direction.INPUT && it.type == 0x0101 }
                ?: error("Missing playback USB streaming terminal")
            if (d.isUac2) {
                val clock = input.clockSourceId
                require(clock > 0 && clock in ac.clockSources) { "No direct playback Clock Source" }
                return UsbProbeTarget(stream, ac.interfaceNumber, null, clock)
            }
            // UAC1 direct chain IT (USB streaming) -> FU -> OT (physical output).
            val feature = ac.featureUnits.singleOrNull { fu ->
                fu.id > 0 && fu.sourceId == input.id && (fu.controls.firstOrNull() ?: 0) and 3 != 0 &&
                    ac.terminals.any { it.direction == UsbAudioTerminal.Direction.OUTPUT &&
                        it.type != 0x0101 && it.sourceId == fu.id }
            }
            return UsbProbeTarget(stream, ac.interfaceNumber, feature, null)
        }
    }
}

/** The port deliberately has no setter, alt switch or streaming API. */
internal interface UsbProbePort : Closeable {
    fun verifyDevice()
    fun hasAudioDriver(number: Int): Boolean
    fun claim(number: Int, detachAudio: Boolean)
    fun speed(): String
    fun read(request: UsbControlRead): ByteArray
    fun release(number: Int)
    fun restore(number: Int)
    fun restoreWithReport(number: Int): String { restore(number); return "" }
}

/** A single IO worker owns this session, including cancellation and detach cleanup. */
internal class UsbProbeSession(
    private val port: UsbProbePort, private val returnToAndroid: Boolean = false,
) : Closeable {
    private enum class State { OPEN, CLAIMING, QUERYING, CLOSED }
    private var state = State.OPEN
    private val claimed = mutableListOf<Int>()
    private val restore = mutableListOf<Int>()
    private var report: StringBuilder? = null

    fun claim(target: UsbProbeTarget, checkAttached: () -> Unit, log: StringBuilder) {
        check(state == State.OPEN)
        checkAttached()
        report = log
        port.verifyDevice()
        state = State.CLAIMING
        val stream = target.stream.interfaceNumber
        // Snapshot both before disconnecting either. Never detach another usbfs owner.
        val numbers = if (target.needsControl) listOf(stream, target.control) else listOf(stream)
        val drivers = numbers.associateWith(port::hasAudioDriver)
        for ((number, attached) in drivers) {
            checkAttached()
            // DISCONNECT_CLAIM can detach a driver and fail during the subsequent claim.
            if (attached) restore += number
            port.claim(number, attached)
            claimed += number
            // Playback hands these audio interfaces to Android even after an earlier unbound open.
            // Probe-only sessions preserve the original binding.
            if (!attached && returnToAndroid) restore += number
            log.appendLine("Claim IF $number · driver=${if (attached) "snd-usb-audio" else "unbound"}")
        }
        state = State.QUERYING
        checkAttached()
    }

    fun query(target: UsbProbeTarget, checkAttached: () -> Unit, log: StringBuilder) {
        claim(target, checkAttached, log)
        log.appendLine(port.speed())
        fun read(request: UsbControlRead): ByteArray {
            checkAttached()
            return port.read(request)
        }
        if (target.clock != null) {
            log.appendLine(UsbControlQueries.uac2Clock(target.control, target.clock, ::read))
        } else {
            // A fixed-rate DAC may stall GET_CUR on the idle alt. Preserve independent FU evidence.
            var endpointError: String? = null
            if (target.readEndpoint) {
                try {
                    log.appendLine(UsbControlQueries.uac1Rate(target.stream.endpointAddress, target.stream.formats, ::read))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    checkAttached()
                    endpointError = "EP GET_CUR failed · ${e.message}"
                    log.appendLine(endpointError)
                }
            } else log.appendLine("EP rate control not advertised · skipped")
            if (target.feature != null) UsbControlQueries.appendUac1Feature(log, target.control, target.feature, ::read)
            else log.appendLine("No direct playback master FU · skipped")
            endpointError?.let { error(it) }
        }
        checkAttached()
    }

    override fun close() {
        if (state == State.CLOSED) return
        state = State.CLOSED
        val errors = mutableListOf<String>()
        fun cleanup(action: () -> Unit) {
            try { action() } catch (e: Exception) { errors += e.message ?: e.javaClass.simpleName }
        }
        try {
            for (number in claimed.asReversed()) cleanup { port.release(number) }
            // Rebind AC first, after all claims are gone. AC can rebind AS itself.
            for (number in restore.asReversed()) cleanup {
                val detail = port.restoreWithReport(number)
                if (detail.isNotEmpty()) report?.appendLine(detail)
            }
        } finally {
            cleanup { port.close() }
        }
        check(errors.isEmpty()) { errors.joinToString(" · ") }
    }
}

internal data class UsbFdCount(val total: Int, val device: Int, val event: Int = 0, val timer: Int = 0) {
    fun auxiliaryDelta(after: UsbFdCount) = "eventfd $event → ${after.event} · timerfd $timer → ${after.timer}"
}

internal object UsbOpenReleaseTest {
    const val CYCLES = 20

    fun run(
        info: UsbAudioDeviceInfo,
        guard: () -> Unit,
        open: () -> UsbProbePort,
        count: () -> UsbFdCount?,
        progress: (Int) -> Unit,
    ): String {
        fun snapshot() = try { count() } catch (_: SecurityException) { null } catch (_: java.io.IOException) { null }
        val before = snapshot()
        var after = before
        var completed = 0
        var auxiliaryChanges = 0
        var elapsed = 0L
        var failure: String? = null
        val samples = linkedMapOf<String, Int>()
        val trace = StringBuilder()
        try {
            check(info.hasPermission) { "USB permission denied" }
            val target = UsbProbeTarget.select(info.descriptors)
            repeat(CYCLES) {
                guard()
                trace.clear()
                val start = System.nanoTime()
                val duration: Long
                try {
                    UsbProbeSession(open()).use { it.query(target, guard, trace) }
                    duration = System.nanoTime() - start
                } finally {
                    after = snapshot()
                    if (trace.isNotEmpty()) {
                        val sample = trace.toString().trimEnd()
                        samples[sample] = (samples[sample] ?: 0) + 1
                    }
                }
                guard()
                check(before == null || after?.device == before.device) { "USB FD count changed or unavailable after close" }
                if (before != null && (after?.event != before.event || after?.timer != before.timer)) auxiliaryChanges++
                elapsed += duration
                completed++
                progress(completed)
            }
            check(before != null && after != null) { "USB FD check unavailable" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = (listOf(e) + e.suppressed).joinToString(" · ") { it.message ?: it.javaClass.simpleName }
        }
        val mean = if (completed == 0) "n/a" else String.format(Locale.ROOT, "%.2f ms", elapsed / 1e6 / completed)
        val last = after
        return buildString {
            appendLine("U3 Open/Release · ${if (failure == null) "PASS" else "FAIL"} · $completed/$CYCLES")
            appendLine(String.format(Locale.ROOT, "VID:PID %04X:%04X · %s", info.vendorId, info.productId, info.uacLabel))
            if (completed == 0) info.speedDiagnostic?.let { appendLine("Descriptor probe speed ${info.speed.label} · $it") }
            if (failure != null) appendLine("Stopped · $failure")
            appendLine("Mean per cycle · $mean")
            if (before != null && last != null) {
                appendLine("FD process ${before.total} → ${last.total} · USB device ${before.device} → ${last.device}")
                appendLine("${before.auxiliaryDelta(last)} · changed vs baseline after $auxiliaryChanges/$completed cycles")
                appendLine(when {
                    before.device != last.device -> "USB FD mismatch · possible leak"
                    completed == CYCLES -> "USB FD count stable after every close"
                    else -> "USB FD check incomplete"
                })
            } else appendLine("FD check unavailable")
            for ((sample, times) in samples) appendLine("\nReadings ×$times\n$sample")
            append("No audio URBs, SET_CUR or streaming alt selection. Do not press Play.")
        }
    }
}
