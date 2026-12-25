package com.sonora.core.audio.usb

/** A descriptor-level choice. Opening still requires permission, device and speed revalidation. */
internal data class UsbRateChoice(
    val stream: UsbAudioStream, val format: UsbAudioFormat, val rateHz: Int, val quirk: UsbQuirk? = null,
) {
    val feedbackBytes get() = quirk?.feedback?.bytes ?: stream.feedbackMaxPacketSize
}

object UsbRatePlan {
    /** A physical sweep requires more than one advertised PCM OUT rate. Never infer rates from capacity. */
    fun sweepMessage(info: UsbAudioDeviceInfo): String {
        val descriptors = info.descriptors
        if (!info.hasPermission || descriptors.control?.version != 0x0100) return "Sweep memerlukan descriptor UAC 1.0"
        val formats = descriptors.playbackStreams.filter { it.formatTag == 1 && it.altSetting > 0 }
            .flatMap { it.formats }
        if (formats.any { it.continuous }) return "Sweep tidak tersedia untuk rentang kontinu"
        val rates = formats.flatMap { it.sampleRates }.distinct().sorted()
        val only = rates.singleOrNull()
        return when {
            rates.isEmpty() -> "Rate playback belum diketahui"
            only == 48_000 && info.vendorId == 0x001F && info.productId == 0x0B21 -> "AB13X hanya mendukung 48000 Hz"
            only != null -> "DAC hanya mendukung $only Hz"
            else -> "${rates.joinToString()} Hz · Sweep fisik belum divalidasi untuk DAC ini"
        }
    }

    internal fun supports(info: UsbAudioDeviceInfo, rateHz: Int): Boolean = choose(info, rateHz) != null

    /** A different advertised rate is never a substitute for the source clock. */
    internal fun choose(info: UsbAudioDeviceInfo, rateHz: Int, preferredBits: Int? = null,
                        quirks: UsbQuirkTable = UsbQuirkTable.production): UsbRateChoice? {
        val d = info.descriptors
        val device = d.device ?: return null
        val ac = d.control ?: return null
        if (!info.hasPermission || rateHz !in 44_100..192_000 || ac.version != 0x0100 ||
            ac.bcdADC != 0x0100 || ac.protocol != 0 || ac.interfaceNumber < 0 ||
            device.configurationCount != 1 || d.configurations.size != 1 ||
            device.vendorId != info.vendorId || device.productId != info.productId) return null
        var alternative: UsbRateChoice? = null
        val candidates = d.playbackStreams.sortedByDescending { quirks.lookup(info, it)?.preferAlternate == true }
        for (stream in candidates) {
            val quirk = quirks.lookup(info, stream)
            if (stream.altSetting <= 0 || stream.interfaceNumber == ac.interfaceNumber ||
                stream.endpointAddress !in 1..15 || stream.protocol != 0 || stream.formatTag != 1 ||
                stream.usage != 0 || !stream.validClockTopology(info, quirk?.feedback) ||
                (stream.classEndpoint?.attributes ?: 0) and 1 == 0) continue
            fun validAlt(alt: Int) = d.interfaces.singleOrNull {
                it.number == stream.interfaceNumber && it.alternateSetting == alt
            } == UsbInterfaceDescriptor(stream.interfaceNumber, alt, 1, 2, 0)
            if (!validAlt(0) || !validAlt(stream.altSetting)) continue
            val terminal = ac.terminals.singleOrNull { it.id == stream.terminalLink } ?: continue
            if (terminal.direction != UsbAudioTerminal.Direction.INPUT || terminal.type != 0x0101) continue
            for (format in stream.formats) {
                if (format.formatType != 1 || format.channels != 2 || !format.accepts(rateHz)) continue
                if (UsbPcmFormat.from(format) == null) continue
                if (!fits(info.speed, stream, format, rateHz)) continue
                val choice = UsbRateChoice(stream, format, rateHz, quirk)
                if (preferredBits == null || format.bitResolution == preferredBits) return choice
                if (format.bitResolution > (alternative?.format?.bitResolution ?: 0)) alternative = choice
            }
        }
        return alternative
    }

    // Mirror PacketPlan's peak packet guard before selecting an alt, including the fractional carry frame.
    private fun fits(speed: UsbSpeed, stream: UsbAudioStream, format: UsbAudioFormat, rateHz: Int): Boolean {
        if (speed != UsbSpeed.FULL && speed != UsbSpeed.HIGH) return false
        if (stream.interval !in 1..16 || stream.maxPacketSize !in 1..0x1fff) return false
        val high = speed == UsbSpeed.HIGH
        val payload = stream.maxPacketSize and 0x7ff
        val extra = stream.maxPacketSize ushr 11
        if (payload > (if (high) 1024 else 1023) || extra == 3 ||
            (extra != 0 && (!high || stream.interval != 1)) ||
            (extra == 1 && payload < 513) || (extra == 2 && payload < 683)) return false
        val ticks = if (high) 8000 else 1000
        val interval = 1 shl (stream.interval - 1)
        if (ticks % interval != 0) return false
        val cadence = ticks / interval
        if (cadence < 1000) return false
        // A trusted async clock may run 1000 ppm fast. Reserve its largest whole frame packet.
        val peakRate = if (stream.synchronization == 1) (rateHz * 1001 + 999) / 1000 else rateHz
        val frames = (peakRate + cadence - 1) / cadence
        return frames * format.channels * format.subslotSize <= payload * (1 + extra)
    }

    /** Keep ownership of the claimed interface. No conversion fallback is allowed in a sweep. */
    internal fun switch(info: UsbAudioDeviceInfo, fromHz: Int, toHz: Int, port: UsbRateSwitchPort) {
        require(fromHz != toHz) { "Sweep requires two distinct rates" }
        val old = requireNotNull(choose(info, fromHz)) { "Unsupported current rate $fromHz Hz" }
        val next = requireNotNull(choose(info, toHz)) { "Unsupported target rate $toHz Hz" }
        require(old.stream.interfaceNumber == next.stream.interfaceNumber) { "Cannot switch to an unclaimed interface" }
        val endpoint = next.stream.endpointAddress
        val rate = byteArrayOf(toHz.toByte(), (toHz ushr 8).toByte(), (toHz ushr 16).toByte())
        fun attached() = check(!port.detached()) { "USB detached during rate switch" }
        fun verify() {
            attached()
            val readback = port.read(UsbControlQueries.uac1Current(endpoint))
            check(rate.contentEquals(readback)) { "GET_CUR did not confirm $toHz Hz" }
        }
        try {
            attached()
            port.fadeOutAndDrain()
            attached()
            port.selectAlt(0)
            attached()
            check(port.setRate(endpoint, rate.copyOf()) == 3) { "SET_CUR failed for $toHz Hz" }
            verify()
            attached()
            port.selectAlt(next.stream.altSetting)
            verify()
            attached()
            port.fadeIn(next)
        } catch (failure: Exception) {
            fun cleanup(action: () -> Unit) {
                try { action() } catch (e: Exception) { if (e !== failure) failure.addSuppressed(e) }
            }
            cleanup { port.cancelAndDrain() }
            cleanup { if (!port.detached()) port.selectAlt(0) }
            throw failure
        }
    }
}

/** Synchronous worker operations on one previously claimed UAC1 AudioStreaming interface. */
internal interface UsbRateSwitchPort {
    fun detached(): Boolean
    fun fadeOutAndDrain()
    fun selectAlt(alt: Int)
    fun setRate(endpoint: Int, payload: ByteArray): Int
    fun read(request: UsbControlRead): ByteArray
    fun fadeIn(choice: UsbRateChoice)
    fun cancelAndDrain()
}
