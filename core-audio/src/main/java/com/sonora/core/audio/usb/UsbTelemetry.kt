package com.sonora.core.audio.usb

/** Compact overview from a live lease. The descriptor describes the layout. Only
 * the rate was read back. Queued PCM excludes silence, padding, the DAC and the decode ring. */
internal fun usbOverview(
    choice: UsbRateChoice, counters: IntArray, clock: UsbFrameClock?,
): String? {
    if (counters.size < 36 || !isoProgress(counters[1], counters[2])) return null
    val format = UsbPcmFormat.from(choice.format) ?: return null
    val feedback = counters[32]
    val sync = when (choice.stream.synchronization) {
        1 -> "Async · Feedback IN"
        2 -> "Adaptive"
        3 -> "Synchronous"
        else -> return null
    }
    return buildString {
        appendLine("VERIFIED · usbfs · GET_CUR "+choice.rateHz+" Hz")
        appendLine("REPORTED · UAC 1.0 · $format · "+choice.format.channels+" ch · $sync")
        if (choice.stream.synchronization == 1) {
            if (feedback > 0) appendLine("ESTIMATED · Feedback "+feedback / 1000.0+" Hz")
            else appendLine("UNAVAILABLE · Feedback · nominal clock")
        }
        appendLine("VERIFIED · URB "+counters[7]+"/"+counters[34]+" · Errors "+counters[3]+
            " · XRuns "+counters[5]+" · Underruns "+counters[6])
        append(if (clock != null) "ESTIMATED · Queued source PCM "+clock.queueMs+" ms" else "UNAVAILABLE · Queued source PCM")
    }
}
