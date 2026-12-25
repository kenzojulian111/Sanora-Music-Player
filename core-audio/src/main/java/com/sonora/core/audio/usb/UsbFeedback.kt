package com.sonora.core.audio.usb

/**
 * Direct playback currently negotiates UAC1 only. Accept a dedicated ISO IN on the
 * same AS alternate, linked by bSynchAddress. No implicit microphone feedback,
 * address guessing or automatic interpretation of non-standard fixed point units.
 */
internal fun UsbAudioStream.validClockTopology(info: UsbAudioDeviceInfo, encoding: UsbFeedbackEncoding? = null): Boolean {
    val width = encoding?.bytes ?: feedbackMaxPacketSize
    if (encoding != null && (synchronization != 1 || feedbackMaxPacketSize !in width..4)) return false
    if (declaredEndpointCount != isoEndpointCount) return false
    if (synchronization in 2..3) return isoEndpointCount == 1 && feedbackEndpointAddress == 0 && synchAddress == 0
    if (synchronization != 1 || isoEndpointCount != 2 || protocol != 0 ||
        feedbackEndpointAddress !in 0x81..0x8f || feedbackEndpointAddress != synchAddress ||
        feedbackSynchAddress != 0 || feedbackRefresh !in 0..9 ||
        // ISO, no synchronization. UAC1 can use legacy usage 0 with an explicit link.
        (feedbackAttributes != 0x11 && feedbackAttributes != 0x01)) return false
    if (info.descriptors.streams.any {
            it.interfaceNumber != interfaceNumber && (it.endpointAddress == feedbackEndpointAddress ||
                it.feedbackEndpointAddress == feedbackEndpointAddress)
        }) return false
    // Width comes from the raw descriptor, then must also match the measured bus speed.
    return when (info.speed) {
        UsbSpeed.FULL -> width == 3 && feedbackInterval == 1 && feedbackRefresh in 1..9
        UsbSpeed.HIGH -> width == 4 && feedbackInterval in 1..8
        else -> false
    }
}

// Only OUT completions count toward the 20 ms volume ramp. Include the slots
// already on the bus, a partially rendered slot and one guard slot.
internal fun IntArray.muteDrainSlots(): Int {
    val slots = this[34]
    val batchMs = this[35]
    check(slots in 8..16 && batchMs in 1..8)
    return slots + (20 + batchMs - 1) / batchMs + 2
}

internal fun usbFeedbackReport(stream: UsbAudioStream, s: IntArray, width: Int = stream.feedbackMaxPacketSize): String = buildString {
    if (stream.feedbackEndpointAddress == 0) {
        append("REPORTED · No feedback endpoint · nominal scheduling")
        return@buildString
    }
    val fixedPoint = if (width == 3) "10.14" else "16.16"
    append("REPORTED · Feedback IN 0x")
    appendLine("${stream.feedbackEndpointAddress.toString(16)} · $fixedPoint · bInterval=${stream.feedbackInterval} · bRefresh=${stream.feedbackRefresh}")
    appendLine("VERIFIED · IN submitted ${s[26]} · returned ${s[27]} · pending ${s[28]} · invalid ${s[29]} · losses ${s[30]} · recoveries ${s[31]} · last errno=${s[33]}")
    if (s[32] > 0) append("ESTIMATED · Filtered feedback ${s[32] / 1000.0} Hz")
    else append("UNAVAILABLE · Feedback unlocked · nominal scheduling")
}
