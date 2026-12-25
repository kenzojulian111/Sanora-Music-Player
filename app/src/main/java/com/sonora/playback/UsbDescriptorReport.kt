package com.sonora.playback

import com.sonora.core.audio.usb.UsbAudioDeviceInfo
import com.sonora.core.audio.usb.UsbAudioFeatureUnit
import com.sonora.core.audio.usb.UsbAudioFormat
import com.sonora.core.audio.usb.UsbSpeed

private fun Int.hex(width: Int = 2) = toUInt().toString(16).uppercase().padStart(width, '0')

private fun UsbAudioFormat.rates(clockBased: Boolean): String = when {
    sampleRates.isNotEmpty() -> "tSamFreq=${sampleRates.joinToString()} Hz"
    continuous -> "tSamFreq=$minRate..$maxRate Hz"
    sampleRateRanges.isNotEmpty() -> "${sampleRateRanges.joinToString()} Hz"
    clockBased -> "RANGE required"
    else -> "Unknown"
}

/** Only descriptor evidence from this probe. Never query the device during formatting or copying. */
internal fun usbDescriptorReport(device: UsbAudioDeviceInfo, raw: ByteArray): String = buildString {
    val descriptors = device.descriptors
    val ac = descriptors.control
    val product = device.displayName.replace('\n', ' ').replace('\r', ' ')
    appendLine("USB DAC descriptors · $product")
    appendLine("VID:PID ${device.vendorId.hex(4)}:${device.productId.hex(4)} · USB speed ${device.speed.label}")
    device.speedDiagnostic?.let { appendLine(it) }
    val usb = descriptors.device
    if (usb != null) appendLine("bcdUSB=0x${usb.bcdUSB.hex(4)} bMaxPacketSize0=${usb.maxPacketSize0}")
    for (config in descriptors.configurations) {
        append("Configuration ${config.value} · bMaxPower=${config.maxPower}")
        // bcdUSB describes capability, not the negotiated USB speed.
        val unitMa = when {
            device.speed == UsbSpeed.SUPER || device.speed == UsbSpeed.SUPER_PLUS -> 8
            device.speed != UsbSpeed.UNKNOWN || (usb != null && usb.bcdUSB in 0x0100..0x02ff) -> 2
            else -> null
        }
        if (unitMa != null) append(" (${config.maxPower * unitMa} mA)")
        appendLine(if (config.attributes and 0x40 != 0) " · self-powered" else " · bus-powered")
    }
    val version = when (ac?.version) {
        0x0100 -> "1.0"
        0x0200 -> "2.0"
        0x0300 -> "3.0"
        else -> "Unknown"
    }
    append("UAC $version")
    if (ac != null) {
        when {
            ac.bcdADC != null -> append(" · bcdADC=0x${ac.bcdADC?.hex(4)}")
            ac.version == 0x0100 -> append(" · inferred from Type I format")
            ac.version != 0 -> append(" · inferred from protocol")
        }
        ac.protocol?.let { append(" · AC protocol=0x${it.hex()}") }
        if (ac.interfaceNumber >= 0) append(" · AC interface=${ac.interfaceNumber}")
    }
    appendLine()
    ac?.clockSources?.forEach { appendLine("Clock Source ID=$it") }
    ac?.terminals?.forEach { terminal ->
        append("${terminal.direction} Terminal ID=${terminal.id} type=0x${terminal.type.hex(4)}")
        if (terminal.channels > 0) append(" channels=${terminal.channels}")
        if (terminal.clockSourceId > 0) append(" clock=${terminal.clockSourceId}")
        if (terminal.sourceId > 0) append(" source=${terminal.sourceId}")
        appendLine()
    }
    ac?.featureUnits?.forEach { unit ->
        appendLine("Feature Unit ID=${unit.id} source=${unit.sourceId}")
        unit.controls.forEachIndexed { index, flags ->
            val channel = if (index == 0) "master" else "ch$index"
            val mask = unit.rawControls[index].hex(if (descriptors.isUac2 || descriptors.isUac3) 8 else 2)
            append("  $channel bmaControls=0x$mask")
            append(" mute=${flags and UsbAudioFeatureUnit.MUTE != 0}")
            appendLine(" volume=${flags and UsbAudioFeatureUnit.VOLUME != 0}")
        }
    }
    val streams = descriptors.playbackStreams
    if (streams.isEmpty()) appendLine("No decoded AudioStreaming OUT formats")
    for (stream in streams) {
        appendLine()
        append("AS OUT interface=${stream.interfaceNumber} alt=${stream.altSetting}")
        stream.protocol?.let { append(" protocol=0x${it.hex()}") }
        if (stream.formatTag != 0) append(" wFormatTag=0x${stream.formatTag.hex(4)}")
        if (stream.terminalLink > 0) append(" bTerminalLink=${stream.terminalLink}")
        appendLine()
        for (format in stream.formats) {
            format.formatType?.let { append("bFormatType=0x${it.hex()} ") }
            val slot = if (ac?.version == 0x0100) "bSubframeSize" else "bSubslotSize"
            append("bNrChannels=${format.channels} $slot=${format.subslotSize} bBitResolution=${format.bitResolution}")
            if (format.clockSourceId > 0) append(" clock=${format.clockSourceId}")
            appendLine()
            appendLine("Rates · ${format.rates(descriptors.isUac2 || descriptors.isUac3)}")
        }
        val sync = when (stream.synchronization) {
            0 -> "None"
            1 -> "Async"
            2 -> "Adaptive"
            3 -> "Sync"
            else -> "Unknown"
        }
        append("OUT EP=0x${stream.endpointAddress.hex()} sync=$sync")
        appendLine(" wMaxPacketSize=${stream.maxPacketSize} bInterval=${stream.interval}")
        stream.classEndpoint?.let { ep ->
            append("CS_ENDPOINT bmAttributes=0x${ep.attributes.hex()} bLockDelayUnits=${ep.lockDelayUnits}")
            appendLine(" wLockDelay=${ep.lockDelay}")
        }
        if (stream.feedbackEndpointAddress == 0) appendLine("Feedback IN · none detected") else {
            append("Feedback IN EP=0x${stream.feedbackEndpointAddress.hex()}")
            appendLine(" maxBytes=${stream.feedbackMaxPacketSize} bInterval=${stream.feedbackInterval}")
        }
    }
    appendLine()
    appendLine("Raw descriptors · ${raw.size} bytes · hex offsets")
    var offset = 0
    while (offset < raw.size) {
        val length = raw[offset].toInt() and 0xff
        append(offset.hex(4))
        if (length !in 2..(raw.size - offset)) {
            appendLine("  Invalid or truncated descriptor (bLength=$length)")
            break
        }
        // STRING descriptors can carry the serial number. The standard device
        // descriptor contains only an index and is safe to include verbatim.
        if (raw[offset + 1].toInt() == 0x03) append("  [STRING omitted]") else {
            for (i in offset until offset + length) append(' ').append((raw[i].toInt() and 0xff).hex())
        }
        appendLine()
        offset += length
    }
}
