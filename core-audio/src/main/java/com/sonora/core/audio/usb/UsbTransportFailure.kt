package com.sonora.core.audio.usb

/** Only these curated messages cross the player/session boundary. Raw details stay in Raw. */
internal data class UsbTransportFailure(
    val summary: String,
    val needsReconnect: Boolean = false,
) {
    fun message(reconnect: Boolean) = summary + if (reconnect) " · Reconnect DAC" else " · Press Play to retry"

    companion object {
        fun native(errno: Int) = when (errno) {
            110 -> UsbTransportFailure("USB timeout (errno=110)")
            19, 108 -> UsbTransportFailure("USB disconnected (errno=$errno)", needsReconnect = true)
            else -> UsbTransportFailure("USB transport error (errno=$errno)")
        }

        val open = UsbTransportFailure("USB open failed", needsReconnect = true)
        val cleanup = UsbTransportFailure("USB cleanup failed")
        val setup = UsbTransportFailure("USB setup failed")
    }
}

private const val STOP_DRAIN_TIMEOUT = 3

// An expired Stop/EOF drain is a close diagnostic. It must never consume a retry.
internal fun usbMusicFailure(rc: Int, stage: Int): UsbTransportFailure? = when {
    rc == 0 || (rc == -110 && stage == STOP_DRAIN_TIMEOUT) -> null
    else -> UsbTransportFailure.native(-rc)
}

/** Mirrors IsoEvent in usb_tone_queue.h. Read on the control thread or after usbMusicRun returns. */
internal fun usbTransferDiagnostic(stats: IntArray, foreground: Boolean): String {
    val stage = when (stats[11]) {
        0 -> "none"
        1 -> "late-completion"
        2 -> "no-progress"
        STOP_DRAIN_TIMEOUT -> "stop-drain-timeout"
        4 -> "submit"
        5 -> "reap"
        6 -> "completion"
        7 -> "detached"
        8 -> "render"
        9 -> "recovery-limit"
        10 -> "feedback-in"
        else -> "unknown"
    }
    return "stage=$stage errno=${stats[14]} elapsedSinceLastCompleteMs=${stats[12]} " +
        "isForeground=$foreground recoveries=${stats[13]} affectedFrames=${stats[15]}"
}
