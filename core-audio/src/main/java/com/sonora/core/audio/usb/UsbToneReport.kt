package com.sonora.core.audio.usb

import java.util.Locale

data class UsbToneStatus(
    val active: Boolean = false,
    val stopping: Boolean = false,
    val deviceId: Int? = null,
    val report: String = "",
)

/** Snapshot of usbToneStats. Timing is derived from successful ISO packets only. */
internal class UsbToneCounters(raw: IntArray) {
    val elapsedMs = raw[0]
    private val submitted = raw[1]
    private val completed = raw[2]
    private val errors = raw[3]
    private val cancelled = raw[4]
    private val xruns = raw[5]
    private val underruns = raw[6]
    private val pending = raw[7]
    private val fifo = raw[8]
    private val nice = raw[9]
    private val discardError = raw[10]

    fun report(
        gainDb: Int, log: String, before: UsbFdCount?, now: UsbFdCount?,
        finished: Boolean, stop: Boolean, detached: Boolean, failure: String? = null,
    ): String = buildString {
        val fdOk = before != null && now != null && before.device == now.device
        val clean = submitted == completed && errors == 0 && cancelled == 0 && pending == 0 &&
            xruns == 0 && underruns == 0 && discardError == 0
        val status = when {
            !finished -> if (stop) "Stopping" else if (submitted > 0) "Running" else "Preparing"
            detached -> "Detached"
            failure != null || !fdOk || !clean -> "FAIL"
            elapsedMs == 60_000 && completed == 7_500 -> "Transport PASS"
            stop -> "Stopped"
            else -> "FAIL · incomplete"
        }
        appendLine("U4 · 440 Hz · $status · $gainDb dB · ramp 20 ms")
        appendLine("001F:0B21 · 48000 Hz / S16LE stereo · 192 B/pkt · 1 ms")
        appendLine(String.format(Locale.ROOT, "Elapsed %.3f / 60 s · 8 URB × 8 packets", elapsedMs / 1000.0))
        appendLine("URB submitted $submitted · completed $completed · errors $errors · cancelled $cancelled")
        appendLine("${if (finished) "Unreaped at close" else "In flight"} $pending · XRuns $xruns · underruns $underruns")
        appendLine("Process FD ${before?.total ?: "?"} → ${now?.total ?: "?"} · USB FD ${before?.device ?: "?"} → ${now?.device ?: "?"}")
        if (before != null && now != null) appendLine(before.auxiliaryDelta(now))
        if (finished && !fdOk) appendLine(if (before == null || now == null) "FD check unavailable" else "USB FD count changed")
        if (discardError != 0) appendLine("DISCARDURB errno=${-discardError}")
        if (fifo > 0) appendLine("SCHED_FIFO priority 1")
        if (fifo < 0) appendLine("SCHED_FIFO errno=${-fifo} · nice -19 ${if (nice > 0) "OK" else "errno=${-nice}"}")
        if (failure != null && !log.contains(failure)) appendLine(failure)
        append(log.trimEnd())
    }.trimEnd()
}
