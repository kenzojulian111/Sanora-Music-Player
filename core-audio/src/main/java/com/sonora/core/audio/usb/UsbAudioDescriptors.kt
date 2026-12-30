package com.sonora.core.audio.usb

/**
 * Parsed USB Audio Class (UAC1/UAC2) descriptors from the raw device descriptor
 * blob Android exposes through UsbDevice.getRawDescriptors().
 *
 * This is the foundation of USB DAC support: capabilities (PCM formats, sample
 * rates for UAC1, channel counts, hardware volume units) are read straight from
 * the device instead of trusting the Android audio framework's summary.
 *
 * Pure Kotlin with no Android imports so it can be unit-tested with synthetic
 * descriptor bytes.
 */
data class UsbAudioTerminal(
    val id: Int,
    val type: Int,
    val channels: Int,
    val direction: Direction,
    /** UAC2 only: bCSourceID of this terminal's clock source, else 0. */
    val clockSourceId: Int = 0,
) {
    enum class Direction { INPUT, OUTPUT }
}

/** A Feature Unit and which channels advertise volume (and mute) controls. */
data class UsbAudioFeatureUnit(
    val id: Int,
    val sourceId: Int,
    /** Number of control groups including channel 0 (master). */
    val controls: List<Int>,
) {
    val hasVolume: Boolean get() = controls.any { it and VOLUME != 0 }
    val hasMute: Boolean get() = controls.any { it and MUTE != 0 }
    companion object {
        const val MUTE = 1
        const val VOLUME = 2
    }
}

/** One PCM format advertised by an AudioStreaming interface (Format Type I). */
data class UsbAudioFormat(
    val channels: Int,
    /** Bytes per sample slot (1..4). */
    val subslotSize: Int,
    val bitResolution: Int,
    /** Explicit discrete rates; empty when only a continuous range is given. */
    val sampleRates: List<Int> = emptyList(),
    val minRate: Int = 0,
    val maxRate: Int = 0,
    /** UAC3 can advertise multiple disjoint valid-frequency ranges. */
    val sampleRateRanges: List<IntRange> = emptyList(),
    /** UAC2 clock source this format's terminal is clocked by, else 0. */
    val clockSourceId: Int = 0,
) {
    val continuous: Boolean get() = minRate > 0 && maxRate >= minRate
    /** Every rate this format can carry, as far as the descriptor states. */
    fun accepts(rate: Int): Boolean =
        rate in sampleRates || (continuous && rate in minRate..maxRate) || sampleRateRanges.any { rate in it }
}

/** One alternate setting of an AudioStreaming interface and its isochronous endpoint. */
data class UsbAudioStream(
    val interfaceNumber: Int,
    val altSetting: Int,
    val endpointAddress: Int,
    val maxPacketSize: Int,
    val interval: Int,
    val synchronization: Int,
    val usage: Int,
    val formats: List<UsbAudioFormat>,
    /** UAC1 AS General wFormatTag (1 = PCM, 2 = PCM8, 3 = Float, >=0x2000 compressed). UAC2: 0. */
    val formatTag: Int,
    /** Explicit feedback IN endpoint of this alt setting, or 0 when absent. */
    val feedbackEndpointAddress: Int = 0,
    val feedbackMaxPacketSize: Int = 0,
    val feedbackInterval: Int = 0,
    /** AS General bTerminalLink identifies the playback signal path for control-plane volume. */
    val terminalLink: Int = 0,
)

data class UsbAudioControl(
    val version: Int,
    val category: Int,
    val terminals: List<UsbAudioTerminal>,
    val featureUnits: List<UsbAudioFeatureUnit>,
    val clockSources: List<Int> = emptyList(),
)

data class UsbAudioDescriptorSet(
    val control: UsbAudioControl? = null,
    val streams: List<UsbAudioStream> = emptyList(),
) {
    val isAudioDevice: Boolean get() = control != null || streams.isNotEmpty()
    val isUac2: Boolean get() = control?.version == 0x0200
    val isUac3: Boolean get() = control?.version == 0x0300
    // Endpoint direction is from the host's side: OUT (no 0x80) carries audio
    // to the DAC, IN (0x80) carries microphone capture back.
    val playbackStreams: List<UsbAudioStream> get() = streams.filter { it.endpointAddress and 0x80 == 0 }
    val captureStreams: List<UsbAudioStream> get() = streams.filter { it.endpointAddress and 0x80 != 0 }
    val hasVolumeControl: Boolean get() = control?.featureUnits?.any { it.hasVolume } == true
    val sampleRates: List<Int> get() = playbackStreams.flatMap { s -> s.formats.flatMap { it.sampleRates } }.distinct().sorted()
    val maxBitResolution: Int get() = playbackStreams.flatMap { s -> s.formats.map { it.bitResolution } }.maxOrNull() ?: 0

    /**
     * UAC2 keeps sample rates behind clock-source control requests, so an empty
     * [sampleRates] list on a UAC2 DAC means "ask the device", not "no rates".
     */
    val sampleRatesRequireQuery: Boolean
        get() = (isUac2 || isUac3) && control?.clockSources?.isNotEmpty() == true &&
            playbackStreams.flatMap { it.formats }.none { it.sampleRates.isNotEmpty() || it.continuous || it.sampleRateRanges.isNotEmpty() }

    /**
     * Exact-rate support. null means the descriptors cannot answer (UAC2 clock
     * query needed). SONORA never resamples: a false or unanswered rate must
     * refuse playback rather than upsample or downsample.
     */
    fun supportsRate(rate: Int): Boolean? = when {
        playbackStreams.isEmpty() -> null
        sampleRatesRequireQuery -> null
        else -> playbackStreams.any { s -> s.formats.any { it.accepts(rate) } }
    }

    /** Preferred playback alt setting: highest bit resolution, then most formats. */
    fun bestPlaybackStream(): UsbAudioStream? = playbackStreams.maxByOrNull { s ->
        (s.formats.maxOfOrNull { it.bitResolution } ?: 0) * 100 + s.formats.size
    }
}

object UsbAudioDescriptorParser {
    private const val DESC_INTERFACE = 0x04
    private const val DESC_ENDPOINT = 0x05
    private const val DESC_CS_INTERFACE = 0x24

    private const val CLASS_AUDIO = 0x01
    private const val SUBCLASS_AUDIOCONTROL = 0x01
    private const val SUBCLASS_AUDIOSTREAMING = 0x02

    // AudioControl interface subtypes (UAC1 and UAC2 share most IDs).
    private const val AC_HEADER = 0x01
    private const val AC_INPUT_TERMINAL = 0x02
    private const val AC_OUTPUT_TERMINAL = 0x03
    private const val AC_FEATURE_UNIT = 0x06
    private const val AC_CLOCK_SOURCE = 0x0A
    private const val AC3_FEATURE_UNIT = 0x07
    private const val AC3_CLOCK_SOURCE = 0x0B

    // AudioStreaming interface subtypes.
    private const val AS_GENERAL = 0x01
    private const val AS_FORMAT_TYPE = 0x02
    private const val AS3_VALID_FREQ_RANGE = 0x02

    private fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)
    private fun le24(b: ByteArray, i: Int) = le16(b, i) or ((b[i + 2].toInt() and 0xff) shl 16)
    private fun le32(b: ByteArray, i: Int) = le16(b, i).toLong() or (le16(b, i + 2).toLong() shl 16)

    /**
     * Reads raw descriptors; tolerates truncated or vendor-specific garbage.
     *
     * Class-specific descriptor payload starts at byte 3: bytes 0-1 are
     * bLength/bDescriptorType and byte 2 is bDescriptorSubtype.
     */
    fun parse(raw: ByteArray): UsbAudioDescriptorSet {
        var version = 0
        var category = 0
        val terminals = mutableListOf<UsbAudioTerminal>()
        val featureUnits = mutableListOf<UsbAudioFeatureUnit>()
        val clockSources = mutableListOf<Int>()
        val streams = mutableListOf<UsbAudioStream>()
        // UAC3 references channel clusters by ID from both terminals and AS headers.
        val clusterChannels = mutableMapOf<Int, Int>()
        var scan = 0
        while (scan + 8 <= raw.size) {
            val length = raw[scan].toInt() and 0xff
            if (length == 0 || scan + length > raw.size) break
            if ((raw[scan + 1].toInt() and 0xff) == 0x26 && length >= 8) {
                val id = le16(raw, scan + 4)
                val channels = raw[scan + 6].toInt() and 0xff
                if (id != 0 && channels > 0) clusterChannels[id] = channels
            }
            scan += length
        }

        var inControl = false
        var inStreaming = false
        var streamInterface = -1
        var altSetting = 0
        var formatTag = 0
        var streamChannels = 0
        var streamTerminalLink = 0
        val formats = mutableListOf<UsbAudioFormat>()
        // All iso endpoints of the current alt setting: the data endpoint
        // plus an optional synchronization/feedback endpoint. Keeping only
        // the last one misclassifies devices whose feedback endpoint follows
        // the data endpoint (the common layout).
        val endpoints = mutableListOf<ByteArray>()

        fun flushStream() {
            if (!inStreaming || formats.isEmpty() || endpoints.isEmpty()) {
                endpoints.clear()
                return
            }
            // Prefer the data endpoint (usage 0), then any OUT endpoint.
            val endpoint = endpoints.firstOrNull { ((it[3].toInt() and 0xff) ushr 4 and 0x3) == 0 }
                ?: endpoints.firstOrNull { it[2].toInt() and 0x80 == 0 }
                ?: endpoints.first()
            // Explicit feedback: a second IN endpoint in this alt setting
            // (usage 1), distinct from the data endpoint. Implicit-feedback
            // devices (capture-rate-driven) have none and pace nominally.
            val isOut = endpoint[2].toInt() and 0x80 == 0
            val feedback = if (!isOut) null else endpoints.firstOrNull { fb ->
                fb !== endpoint && fb[2].toInt() and 0x80 != 0 &&
                    ((fb[3].toInt() and 0xff) ushr 4 and 0x3) == 1
            } ?: endpoints.firstOrNull { fb ->
                fb !== endpoint && fb[2].toInt() and 0x80 != 0
            }
            endpoints.clear()
            if (endpoint.size < 7) return
            val attributes = endpoint[3].toInt() and 0xff
            val clockSourceId = if (version >= 0x0200) {
                terminals.firstOrNull { it.id == streamTerminalLink }?.clockSourceId ?: 0
            } else 0
            streams += UsbAudioStream(
                interfaceNumber = streamInterface,
                altSetting = altSetting,
                endpointAddress = endpoint[2].toInt() and 0xff,
                maxPacketSize = le16(endpoint, 4),
                interval = endpoint[6].toInt() and 0xff,
                synchronization = attributes ushr 2 and 0x3,
                usage = attributes ushr 4 and 0x3,
                formats = formats.map { if (clockSourceId != 0) it.copy(clockSourceId = clockSourceId) else it },
                formatTag = formatTag,
                feedbackEndpointAddress = feedback?.let { it[2].toInt() and 0xff } ?: 0,
                feedbackMaxPacketSize = feedback?.let { le16(it, 4) and 0x7ff } ?: 0,
                feedbackInterval = feedback?.let { if (it.size >= 7) it[6].toInt() and 0xff else 0 } ?: 0,
                terminalLink = streamTerminalLink,
            )
        }

        var i = 0
        while (i + 2 <= raw.size) {
            val length = raw[i].toInt() and 0xff
            if (length == 0 || i + length > raw.size) break
            val type = raw[i + 1].toInt() and 0xff
            val d = raw.copyOfRange(i, i + length)
            when (type) {
                DESC_INTERFACE -> if (d.size >= 9) {
                    flushStream()
                    formats.clear()
                    endpoints.clear()
                    streamChannels = 0
                    streamTerminalLink = 0
                    val interfaceClass = d[5].toInt() and 0xff
                    val subClass = d[6].toInt() and 0xff
                    val protocol = d[7].toInt() and 0xff
                    if (interfaceClass == CLASS_AUDIO && protocol == 0x30) version = 0x0300
                    streamInterface = d[2].toInt() and 0xff
                    altSetting = d[3].toInt() and 0xff
                    val audio = interfaceClass == CLASS_AUDIO
                    inControl = audio && subClass == SUBCLASS_AUDIOCONTROL
                    inStreaming = audio && subClass == SUBCLASS_AUDIOSTREAMING
                    if (inStreaming) formatTag = 0
                }
                DESC_ENDPOINT -> if (inStreaming && d.size >= 7 && (d[3].toInt() and 0x03) == 0x01) {
                    // Isochronous endpoint (data and/or feedback): the only
                    // transfer type audio streaming uses.
                    endpoints += d
                }
                DESC_CS_INTERFACE -> if (d.size >= 3 && inStreaming) when (d[2].toInt() and 0xff) {
                    AS_GENERAL -> {
                        if (d.size >= 4) streamTerminalLink = d[3].toInt() and 0xff
                        if (version == 0x0300) {
                            // UAC3 AS General advertises PCM in bmFormats bit 0,
                            // with channel count referenced by wClusterDescrID.
                            if (d.size >= 23 && (rawU64(d, 10) and 1L) != 0L) {
                                val clusterId = le16(d, 8)
                                streamChannels = clusterChannels[clusterId] ?: 0
                                val subslot = d[18].toInt() and 0xff
                                val bits = d[19].toInt() and 0xff
                                if (streamChannels > 0 && subslot in 1..4 && bits in 1..(subslot * 8)) {
                                    formats += UsbAudioFormat(streamChannels, subslot, bits)
                                }
                            }
                        } else if (version == 0x0200) {
                            // bTerminalLink[3] bmControls[4] bFormatType[5] bmFormats[6..9]
                            // bNrChannels[10] bmChannelConfig[11..14] iChannelNames[15]
                            if (d.size >= 11) streamChannels = d[10].toInt() and 0xff
                        } else if (d.size >= 7) {
                            formatTag = le16(d, 5) // bTerminalLink[3] bDelay[4] wFormatTag[5..6]
                        }
                    }
                    AS3_VALID_FREQ_RANGE -> if (version == 0x0300) {
                        if (d.size >= 11 && formats.isNotEmpty()) {
                            val range = le32(d, 3).toInt()..le32(d, 7).toInt()
                            if (range.first > 0 && range.last >= range.first) {
                                for (idx in formats.indices) formats[idx] = formats[idx].copy(
                                    sampleRateRanges = formats[idx].sampleRateRanges + listOf(range),
                                )
                            }
                        }
                    } else if (d.size >= 6 && d[3].toInt() == 1) { // UAC1/UAC2 FORMAT_TYPE_I
                        if (version == 0x0200) {
                            // bFormatType[3] bSubslotSize[4] bBitResolution[5]
                            formats += UsbAudioFormat(streamChannels, d[4].toInt() and 0xff, d[5].toInt() and 0xff)
                        } else if (d.size >= 8) {
                            // bFormatType[3] bNrChannels[4] bSubframeSize[5]
                            // bBitResolution[6] bSamFreqType[7] tSamFreq[8..]
                            val channels = d[4].toInt() and 0xff
                            val subslot = d[5].toInt() and 0xff
                            val bits = d[6].toInt() and 0xff
                            val freqType = d[7].toInt() and 0xff
                            when {
                                // tSamFreq[0] at [8..10], tSamFreq[1] at [11..13].
                                freqType == 0 && d.size >= 14 ->
                                    formats += UsbAudioFormat(channels, subslot, bits,
                                        minRate = le24(d, 8), maxRate = le24(d, 11))
                                freqType > 0 -> {
                                    val rates = (0 until freqType).mapNotNull { n ->
                                        val at = 8 + n * 3
                                        if (at + 3 <= d.size) le24(d, at) else null
                                    }
                                    formats += UsbAudioFormat(channels, subslot, bits, sampleRates = rates.distinct().sorted())
                                }
                            }
                        }
                    }
                } else if (d.size >= 3 && inControl) when (d[2].toInt() and 0xff) {
                    AC_HEADER -> if (d.size >= 5) {
                        version = le16(d, 3) // bcdADC[3..4]
                        category = if (version == 0x0200 && d.size >= 6) d[5].toInt() and 0xff else 0
                    }
                    AC_INPUT_TERMINAL -> {
                        // UAC1: id[3] type[4..5] assoc[6] channels[7]
                        // UAC2: id[3] type[4..5] assoc[6] cSourceId[7] channels[8]
                        val needed = when (version) { 0x0300 -> 20; 0x0200 -> 9; else -> 8 }
                        if (d.size >= needed) terminals += UsbAudioTerminal(
                            id = d[3].toInt() and 0xff,
                            type = le16(d, 4),
                            channels = when (version) {
                                0x0300 -> clusterChannels[le16(d, 12)] ?: 0
                                0x0200 -> d[8].toInt() and 0xff
                                else -> d[7].toInt() and 0xff
                            },
                            direction = UsbAudioTerminal.Direction.INPUT,
                            clockSourceId = if (version >= 0x0200) d[7].toInt() and 0xff else 0,
                        )
                    }
                    AC_OUTPUT_TERMINAL -> if (d.size >= 6) terminals += UsbAudioTerminal(
                        id = d[3].toInt() and 0xff,
                        type = le16(d, 4),
                        channels = 0,
                        direction = UsbAudioTerminal.Direction.OUTPUT,
                    )
                    AC_FEATURE_UNIT, AC3_FEATURE_UNIT -> if (
                        (version == 0x0300 && (d[2].toInt() and 0xff) == AC3_FEATURE_UNIT ||
                            version != 0x0300 && (d[2].toInt() and 0xff) == AC_FEATURE_UNIT) && d.size >= 5
                    ) {
                        val id = d[3].toInt() and 0xff
                        val sourceId = d[4].toInt() and 0xff
                        // UAC1: bControlSize[5], controls from [6].
                        // UAC2: no bControlSize, controls are 4 bytes from [5].
                        val controlSize = if (version >= 0x0200) 4 else d[5].toInt() and 0xff
                        val controls = mutableListOf<Int>()
                        var at = if (version >= 0x0200) 5 else 6
                        val end = if (version == 0x0300) d.size - 2 else d.size
                        while (controlSize in 1..4 && at + controlSize <= end) {
                            var value = 0
                            for (n in 0 until controlSize) value = value or ((d[at + n].toInt() and 0xff) shl (8 * n))
                            // Normalize UAC2/3 two-bit control fields to the UAC1 flags
                            // consumed by UsbAudioFeatureUnit.hasVolume/hasMute.
                            controls += if (version >= 0x0200) {
                                (if (value and 0x3 != 0) UsbAudioFeatureUnit.MUTE else 0) or
                                    (if (value and 0xC != 0) UsbAudioFeatureUnit.VOLUME else 0)
                            } else value
                            at += controlSize
                        }
                        featureUnits += UsbAudioFeatureUnit(id, sourceId, controls)
                    }
                    AC_CLOCK_SOURCE, AC3_CLOCK_SOURCE -> if (
                        (version == 0x0300 && (d[2].toInt() and 0xff) == AC3_CLOCK_SOURCE ||
                            version != 0x0300 && (d[2].toInt() and 0xff) == AC_CLOCK_SOURCE) && d.size >= 4
                    ) clockSources += d[3].toInt() and 0xff
                }
            }
            i += length
        }
        flushStream()

        val control = if (version != 0 || terminals.isNotEmpty() || featureUnits.isNotEmpty() || clockSources.isNotEmpty()) {
            UsbAudioControl(version, category, terminals, featureUnits, clockSources)
        } else null
        return UsbAudioDescriptorSet(control, streams)
    }

    private fun rawU64(bytes: ByteArray, at: Int): Long {
        var value = 0L
        for (n in 0 until 8) value = value or ((bytes[at + n].toLong() and 0xff) shl (n * 8))
        return value
    }
}
