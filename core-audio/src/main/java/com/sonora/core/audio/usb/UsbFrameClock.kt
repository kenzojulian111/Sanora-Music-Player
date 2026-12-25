package com.sonora.core.audio.usb

/** Session counters span gapless tracks. The presentation estimate is track-relative, from
 * reaped URBs only. Silence, padding, lookahead and time spent waiting never advance it. */
internal data class UsbFrameClock(
    val generation: Long,
    val decodedFrames: Long,
    val submittedFrames: Long,
    val completedFrames: Long,
    val discardedFrames: Long,
    val timelineFrames: Long,
    val estimatedPresentationFrames: Long,
    val rate: Int,
    val exactPacket: Boolean,
) {
    val estimatedQueuedFrames get() = submittedFrames - completedFrames - discardedFrames
    val positionMs get() = estimatedPresentationFrames * 1000L / rate
    val queueMs get() = estimatedQueuedFrames * 1000L / rate

    fun report() = "VERIFIED · Session frames decoded $decodedFrames · submitted $submittedFrames · completed $completedFrames · discarded $discardedFrames\n" +
        "ESTIMATED · Queued source PCM $estimatedQueuedFrames ($queueMs ms) · timeline $timelineFrames · track generation $generation · presentation $estimatedPresentationFrames ($positionMs ms)\n" +
        "UNAVAILABLE · DAC internal latency"

    companion object {
        fun read(session: Long, stats: IntArray, position: LongArray?, rate: Int): UsbFrameClock? {
            if (session <= 0 || position == null || position.size < 5 || position[0] != session ||
                stats.size < 26 || rate <= 0 || position[1] < 0 || position[2] < 0 || position[3] < 0) return null
            fun frames(i: Int) = (stats[i].toLong() and 0xffffffffL) or (stats[i + 1].toLong() shl 32)
            val submitted = frames(18)
            val completed = frames(20)
            val discarded = frames(22)
            val timeline = frames(24)
            if (submitted !in 0..position[2] || completed !in 0..submitted ||
                discarded !in 0..(submitted - completed) || timeline !in 0..submitted) return null
            return UsbFrameClock(position[1], position[2], submitted, completed, discarded, timeline,
                position[3], rate, position[4] == 1L && completed > 0)
        }
    }
}

internal fun usbPayloadEvidence(requested: Boolean, channels: Int, narrowed: Boolean, exactPacket: Boolean?): String {
    val detail = when {
        !requested -> "REPORTED · DSP mode"
        channels != 2 -> "REPORTED · PCM exact unavailable · channel mapping"
        narrowed -> "REPORTED · PCM exact unavailable · DAC bit depth limit"
        exactPacket == null -> "UNAVAILABLE · PCM exact status"
        exactPacket -> "VERIFIED · Latest rendered packet used integer passthrough"
        else -> "REPORTED · PCM exact requested · waiting for steady unity gain"
    }
    return "$detail\nREPORTED · Ramps, mute, non-unity trim and gaps excluded · end-to-end bit-perfect unverified"
}
