package com.sonora.core.audio.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.media.AudioFormat
import com.sonora.core.audio.*

/** USB playback candidate chosen from the DAC's own descriptors. */
internal data class UsbPlaybackTarget(
    val device: UsbAudioDeviceInfo,
    val stream: UsbAudioStream,
    val format: UsbAudioFormat,
    /** Android PCM encoding matching the endpoint's subslot size. */
    val encoding: Int,
    /**
     * True when the rate is not advertised in the descriptors (UAC2): the
     * clock must be set explicitly and read back before streaming. Such
     * candidates always rank below exact-rate descriptor matches.
     */
    val needsClockQuery: Boolean = false,
    /** UAC2 clock source to program, resolved from the format's terminal. */
    val clockSourceId: Int = 0,
)

/**
 * Exact-rate USB playback candidate, or null.
 *
 * Never resamples: a DAC advertising a different rate is skipped. UAC2
 * devices (rates behind a clock query) are included as lower-priority
 * candidates — UsbPcmAudioOutput proves the rate by setting the clock and
 * reading it back before any URB is submitted, and falls back to the
 * platform USB audio path if that verification fails.
 */
internal fun selectUsbPlaybackTarget(devices: List<UsbAudioDeviceInfo>, rate: Int, channels: Int): UsbPlaybackTarget? {
    var best: UsbPlaybackTarget? = null
    var bestScore = -1
    for (device in devices) {
        if (!device.hasPermission) continue
        val descriptors = device.descriptors
        data class Candidate(val stream: UsbAudioStream, val format: UsbAudioFormat, val needsClockQuery: Boolean, val score: Int)
        val match = descriptors.playbackStreams
            .filter { it.altSetting > 0 }
            .mapNotNull { stream ->
                val matching = stream.formats.filter { it.channels == channels }
                val exact = matching
                    .filter { it.accepts(rate) }
                    .maxByOrNull { it.bitResolution }
                if (exact != null) {
                    Candidate(stream, exact, false, 1_000_000 + exact.bitResolution * 1000 + stream.maxPacketSize)
                } else if (descriptors.sampleRatesRequireQuery) {
                    val format = matching.maxByOrNull { it.bitResolution } ?: return@mapNotNull null
                    Candidate(stream, format, true, format.bitResolution * 1000 + stream.maxPacketSize)
                } else {
                    null
                }
            }
            .maxByOrNull { it.score } ?: continue
        val encoding = when (match.format.subslotSize) {
            2 -> AudioFormat.ENCODING_PCM_16BIT
            3 -> AudioFormat.ENCODING_PCM_24BIT_PACKED
            else -> AudioFormat.ENCODING_PCM_32BIT
        }
        val clockSourceId = match.format.clockSourceId.takeIf { it != 0 }
            ?: descriptors.control?.clockSources?.singleOrNull()
            ?: 0
        // Rank across devices too: an exact-rate match anywhere beats a
        // clock-query candidate on an earlier device.
        if (match.score > bestScore) {
            bestScore = match.score
            best = UsbPlaybackTarget(device, match.stream, match.format, encoding, match.needsClockQuery, clockSourceId)
        }
    }
    return best
}

/**
 * Isochronous USB output: claims the DAC's streaming interface (detaching the
 * kernel driver), selects the alternate setting and hands the usbfs file
 * descriptor to the native URB feeder. Packet pacing stays at the exact source
 * rate; the native side refuses a rate that does not fit the endpoint.
 */
internal class UsbPcmAudioOutput(
    private val manager: UsbAudioRouteManager,
    private val target: UsbPlaybackTarget,
    private val gain: Double,
    private val dither: Boolean,
) : PcmOutput {
    companion object { @Volatile var diagnostics = "USB isochronous idle" }

    private var connection: UsbDeviceConnection? = null
    private var claimed: UsbInterface? = null
    private var rate = 0
    private var encoding: Int? = null
    private var channels = 0
    private var running = false

    // Raw isochronous output bypasses the Android mixer entirely, but it is
    // only bit-perfect while the native DSP fast path is untouched (no EQ,
    // replay gain, dither or dry/wet compare fade). Never claim otherwise.
    override val perfect get() = runCatching { !NativeEngine.dspProcessing() }.getOrDefault(false)
    override val actualEncoding get() = encoding
    override val underruns: Int? get() = null
    override val diagnosticsText get() = diagnostics

    override fun clientInfo() = ClientStreamInfo(
        backend = "USB isochronous",
        requestedRate = rate.takeIf { it > 0 },
        actualRate = rate.takeIf { it > 0 },
        requestedEncoding = encodingName(encoding),
        actualEncoding = encodingName(encoding),
        channels = channels.takeIf { it > 0 },
        requestedChannels = NativeEngine.sourceChannels(),
        actualChannels = channels.takeIf { it > 0 },
        requestedSharingMode = "Exclusive",
        sharingMode = "Exclusive (usbfs)",
        requestedPerformanceMode = "None",
        actualPerformanceMode = "None",
        streamState = if (running) "Playing" else null,
    )

    override fun refreshDiagnostics() {
        diagnostics = NativeEngine.report().lineSequence().firstOrNull { it.startsWith("USB ISO") }
            ?: "USB isochronous ${if (running) "active" else "idle"}"
    }

    override fun start(plan: StreamPlan, deviceId: Int, burst: Int, record: (MixerRequest) -> Unit) {
        UsbAudioRuntime.requireLegacyPlaybackEnabled()
        val device = manager.device(target.device.deviceId)
            ?: throw OutputRejected(OpenFailure.DEVICE_DISCONNECTED, "USB audio device detached")
        val stream = target.stream
        val audioInterface = findInterface(device, stream)
            ?: throw OutputRejected(OpenFailure.FORMAT_UNSUPPORTED,
                "USB streaming interface ${stream.interfaceNumber}/${stream.altSetting} not found")
        val opened = manager.openConnection(target.device.deviceId)
            ?: throw OutputRejected(OpenFailure.PERMISSION_DENIED, "USB permission not granted")
        if (!opened.claimInterface(audioInterface, true)) {
            opened.close()
            throw OutputRejected(OpenFailure.EXCLUSIVE_UNAVAILABLE, "USB audio interface is busy")
        }
        // UAC2: program the clock source before selecting the streaming alt
        // setting, and only proceed if the device reads the exact rate back.
        if ((target.device.descriptors.isUac2 || target.device.descriptors.isUac3) && !setUac2ClockRate(opened, device, plan.rate)) {
            opened.releaseInterface(audioInterface)
            opened.close()
            throw OutputRejected(OpenFailure.FORMAT_UNSUPPORTED,
                "USB DAC clock does not accept ${plan.rate} Hz")
        }
        if (!opened.setInterface(audioInterface)) {
            opened.releaseInterface(audioInterface)
            opened.close()
            throw OutputRejected(OpenFailure.PLATFORM_REJECTED_REQUEST, "USB alt setting ${stream.altSetting} rejected")
        }
        // UAC1: per-endpoint sample frequency, best effort. Devices whose
        // rate is fixed by their (already rate-matched) alt setting may not
        // implement SET_CUR; the packet pacing still determines the rate.
        if (!target.device.descriptors.isUac2 && !target.device.descriptors.isUac3) {
            setUac1EndpointRate(opened, device, stream, plan.rate)
        }
        connection = opened
        claimed = audioInterface
        channels = NativeEngine.sourceChannels()
        rate = plan.rate
        val chosen = target.encoding
        encoding = chosen
        checkNativeOpen(NativeEngine.configureOutput(chosen, rate, false, false, false, gain, dither), false)
        val bytes = when (chosen) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            else -> 4
        }
        // Resume before submitting URBs so the first packets carry audio,
        // not a gated pre-roll of silence. If the USB start then fails, the
        // core is parked again before the negotiation falls through.
        check(NativeEngine.nativeResume() == 0) { "Native resume failed" }
        val result = NativeEngine.usbStart(
            opened.fileDescriptor, stream.endpointAddress, bytes, stream.maxPacketSize, stream.interval,
            stream.feedbackEndpointAddress, stream.feedbackMaxPacketSize,
        )
        if (result != 0) {
            runCatching { NativeEngine.nativePause() }
            release()
            throw OutputRejected(OpenFailure.PLATFORM_REJECTED_REQUEST, "USB isochronous start failed: ${NativeEngine.report()}")
        }
        running = true
        UsbAudioRuntime.activate(this, readHardwareVolumePercent())
        record(MixerRequest(true))
        diagnostics = "USB isochronous ${target.format.bitResolution}-bit at $rate Hz · endpoint ${stream.endpointAddress} · exclusive"
    }

    // The native feeder keeps streaming (silence while gated) across pause,
    // so pause/resume need no feeder handshake. Seek is different: packets
    // already queued in URBs would still play, so flush discards and
    // requeues them (the caller then resets the ring and resumes).
    override fun pauseFeeder() {}
    override fun flushForSeek() {
        check(NativeEngine.usbFlush() == 0) { "USB isochronous flush failed: ${NativeEngine.report()}" }
    }
    override fun resumeFeeder() {}

    override fun stop() = release()

    /** Sets DAC Feature Unit master volume. False means this device cannot accept the request. */
    internal fun setHardwareVolumePercent(percent: Float): Boolean {
        val conn = connection ?: return false
        val device = manager.device(target.device.deviceId) ?: return false
        val controlInterface = findAudioControlInterface(device) ?: return false
        val feature = target.device.descriptors.control?.featureUnits?.firstOrNull { it.hasVolume } ?: return false
        val channels = volumeChannels(feature)
        if (channels.isEmpty()) return false
        for (channel in channels) {
            val range = volumeRange(conn, controlInterface.id, feature.id, channel, target.device.descriptors.isUac2 || target.device.descriptors.isUac3) ?: return false
            val targetDb = (range.first + (range.second - range.first) * percent.coerceIn(0f, 100f) / 100f).toInt()
            val request = byteArrayOf(targetDb.toByte(), (targetDb shr 8).toByte())
            val index = (feature.id shl 8) or controlInterface.id
            val value = (0x02 shl 8) or channel // VOLUME_CONTROL, selected channel
            val written = runCatching { conn.controlTransfer(0x21, 0x01, value, index, request, 2, 1000) }.getOrDefault(-1)
            if (written != 2) return false
        }
        return readHardwareVolumePercent()?.let { UsbAudioRuntime.updateVolume(it); true } ?: false
    }

    private fun readHardwareVolumePercent(): Float? {
        val conn = connection ?: return null
        val device = manager.device(target.device.deviceId) ?: return null
        val controlInterface = findAudioControlInterface(device) ?: return null
        val feature = target.device.descriptors.control?.featureUnits?.firstOrNull { it.hasVolume } ?: return null
        val uac2 = target.device.descriptors.isUac2 || target.device.descriptors.isUac3
        val channels = volumeChannels(feature)
        if (channels.isEmpty()) return null
        val values = channels.mapNotNull { channel ->
            val (minimum, maximum) = volumeRange(conn, controlInterface.id, feature.id, channel, uac2) ?: return@mapNotNull null
            val data = ByteArray(2)
            val index = (feature.id shl 8) or controlInterface.id
            val value = (0x02 shl 8) or channel
            val read = runCatching { conn.controlTransfer(0xa1, 0x81, value, index, data, 2, 1000) }.getOrDefault(-1)
            if (read != 2 || maximum <= minimum) null else {
                val current = ((data[0].toInt() and 0xff) or (data[1].toInt() shl 8)).toShort().toInt()
                ((current - minimum) * 100f / (maximum - minimum)).coerceIn(0f, 100f)
            }
        }
        return values.takeIf { it.size == channels.size }?.average()?.toFloat()
    }

    private fun volumeChannels(feature: UsbAudioFeatureUnit): List<Int> {
        val channelControls = feature.controls.withIndex().filter { it.value and UsbAudioFeatureUnit.VOLUME != 0 }.map { it.index }
        return if (0 in channelControls) listOf(0) else channelControls
    }

    private fun volumeRange(connection: UsbDeviceConnection, controlInterface: Int, featureId: Int, channel: Int, uac2: Boolean): Pair<Int, Int>? {
        val index = (featureId shl 8) or controlInterface
        val value = (0x02 shl 8) or channel
        if (uac2) {
            // UAC2 GET_RANGE: count followed by (minimum, maximum, resolution) signed 1/256 dB tuples.
            val header = ByteArray(2)
            val headerRead = runCatching { connection.controlTransfer(0xa1, 0x82, value, index, header, 2, 1000) }.getOrDefault(-1)
            if (headerRead != 2) return null
            val ranges = (header[0].toInt() and 0xff) or ((header[1].toInt() and 0xff) shl 8)
            if (ranges !in 1..64) return null
            val data = ByteArray(2 + ranges * 6)
            val read = runCatching { connection.controlTransfer(0xa1, 0x82, value, index, data, data.size, 1000) }.getOrDefault(-1)
            if (read < 8) return null
            fun signed16(at: Int) = ((data[at].toInt() and 0xff) or (data[at + 1].toInt() shl 8)).toShort().toInt()
            if (read < 8) return null
            return signed16(2) to signed16(4)
        }
        fun query(selector: Int): Int? {
            val data = ByteArray(2)
            val read = runCatching { connection.controlTransfer(0xa1, selector, value, index, data, 2, 1000) }.getOrDefault(-1)
            return if (read == 2) ((data[0].toInt() and 0xff) or (data[1].toInt() shl 8)).toShort().toInt() else null
        }
        return query(0x82)?.let { min -> query(0x83)?.let { max -> min to max } }
    }

    private fun release() {
        UsbAudioRuntime.deactivate(this)
        if (running) {
            running = false
            runCatching { NativeEngine.usbStop() }
        }
        claimed?.let { runCatching { connection?.releaseInterface(it) } }
        claimed = null
        connection?.let { runCatching { it.close() } }
        connection = null
        diagnostics = "USB isochronous stopped"
    }

    private fun findAudioControlInterface(device: UsbDevice): UsbInterface? {
        for (c in 0 until device.configurationCount) {
            val configuration = device.getConfiguration(c)
            for (i in 0 until configuration.interfaceCount) {
                val iface = configuration.getInterface(i)
                if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO &&
                    iface.interfaceSubclass == 0x01 // AUDIOCONTROL
                ) return iface
            }
        }
        return null
    }

    /**
     * UAC2 SAM_FREQ_CONTROL: SET_CUR the rate on this target's clock source
     * (falling back to every clock the control interface advertises), then
     * GET_CUR it back. True only when the device confirms the exact rate;
     * anything else falls back to the platform USB audio path via the
     * caller's OutputRejected, never a resampled stream.
     */
    private fun setUac2ClockRate(connection: UsbDeviceConnection, device: UsbDevice, rate: Int): Boolean {
        val control = device.let { target.device.descriptors.control } ?: return false
        val controlInterface = findAudioControlInterface(device) ?: return false
        val clockIds = buildList {
            if (target.clockSourceId != 0) add(target.clockSourceId)
            addAll(control.clockSources.filter { it != target.clockSourceId })
        }
        val setData = byteArrayOf(
            (rate and 0xff).toByte(), ((rate shr 8) and 0xff).toByte(),
            ((rate shr 16) and 0xff).toByte(), ((rate shr 24) and 0xff).toByte(),
        )
        for (clockId in clockIds) {
            val value = (1 shl 8) or clockId // SAM_FREQ_CONTROL=1 in the high byte
            val index = controlInterface.id shl 8
            val written = runCatching {
                connection.controlTransfer(0x21, 0x01, value, index, setData, setData.size, 1000)
            }.getOrDefault(-1)
            if (written != setData.size) continue
            val readBack = ByteArray(4)
            val read = runCatching {
                connection.controlTransfer(0xa1, 0x81, value, index, readBack, readBack.size, 1000)
            }.getOrDefault(-1)
            if (read != 4) continue
            val actual = (readBack[0].toInt() and 0xff) or
                ((readBack[1].toInt() and 0xff) shl 8) or
                ((readBack[2].toInt() and 0xff) shl 16) or
                ((readBack[3].toInt() and 0xff) shl 24)
            if (actual == rate) return true
        }
        return false
    }

    /** UAC1 per-endpoint SAM_FREQ_CONTROL (3-byte rate), best effort. */
    private fun setUac1EndpointRate(
        connection: UsbDeviceConnection,
        device: UsbDevice,
        stream: UsbAudioStream,
        rate: Int,
    ) {
        val controlInterface = findAudioControlInterface(device) ?: return
        val data = byteArrayOf(
            (rate and 0xff).toByte(), ((rate shr 8) and 0xff).toByte(), ((rate shr 16) and 0xff).toByte(),
        )
        runCatching {
            connection.controlTransfer(
                0x22, 0x01, 1 shl 8,
                (controlInterface.id shl 8) or stream.endpointAddress,
                data, data.size, 1000,
            )
        }
    }

    private fun findInterface(device: UsbDevice, stream: UsbAudioStream): UsbInterface? {
        for (c in 0 until device.configurationCount) {
            val configuration = device.getConfiguration(c)
            for (i in 0 until configuration.interfaceCount) {
                val iface = configuration.getInterface(i)
                if (iface.id == stream.interfaceNumber &&
                    iface.alternateSetting == stream.altSetting &&
                    iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO
                ) return iface
            }
        }
        return null
    }
}

/** Process-wide USB audio state shared by the app UI and the native engine. */
object UsbAudioRuntime {
    // U2–U6: Android USB permission is for inspection only. Test tones in U4–U6
    // must use their own attenuated path, never this legacy unity-gain sink.
    private const val LEGACY_PLAYBACK_ENABLED = false

    internal fun requireLegacyPlaybackEnabled() {
        check(LEGACY_PLAYBACK_ENABLED) { "Raw USB playback (including DoP) is disabled during USB testing" }
    }

    @Volatile var manager: UsbAudioRouteManager? = null
    @Volatile private var activeOutput: UsbPcmAudioOutput? = null
    private val _hardwareVolumePercent = kotlinx.coroutines.flow.MutableStateFlow<Float?>(null)
    val hardwareVolumePercent: kotlinx.coroutines.flow.StateFlow<Float?> = _hardwareVolumePercent
    internal fun activate(output: UsbPcmAudioOutput, volume: Float?) { activeOutput = output; _hardwareVolumePercent.value = volume }
    internal fun deactivate(output: UsbPcmAudioOutput) { if (activeOutput === output) { activeOutput = null; _hardwareVolumePercent.value = null } }
    internal fun updateVolume(value: Float) { _hardwareVolumePercent.value = value }
    fun setHardwareVolumePercent(value: Float): Boolean = activeOutput?.setHardwareVolumePercent(value) == true
}
