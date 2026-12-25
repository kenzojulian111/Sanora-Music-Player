package com.sonora.core.audio.usb

data class UsbDeviceDescriptor(
    val bcdUSB: Int,
    val maxPacketSize0: Int,
    val vendorId: Int,
    val productId: Int,
    val configurationCount: Int,
)

data class UsbConfigurationDescriptor(
    val value: Int,
    val attributes: Int,
    /** Raw bMaxPower. Units depend on the bus generation. */
    val maxPower: Int,
)

/** Retain non-audio interfaces and zero-bandwidth alts for checking claim targets. */
data class UsbInterfaceDescriptor(
    val number: Int,
    val alternateSetting: Int,
    val interfaceClass: Int,
    val subclass: Int,
    val protocol: Int,
)

/** UAC1/2 class-specific AS endpoint descriptor, separate from the standard endpoint. */
data class UsbClassEndpoint(val attributes: Int, val lockDelayUnits: Int, val lockDelay: Int)

/**
 * Parsed USB Audio Class (UAC1/UAC2/UAC3) descriptors from the raw descriptor
 * blob Android exposes through UsbDeviceConnection.getRawDescriptors().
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
    /** UAC2/3 bCSourceID of this terminal's clock source, else 0. */
    val clockSourceId: Int = 0,
    /** bSourceID on an output terminal. */
    val sourceId: Int = 0,
) {
    enum class Direction { INPUT, OUTPUT }
}

/** A Feature Unit and which channels advertise volume (and mute) controls. */
data class UsbAudioFeatureUnit(
    val id: Int,
    val sourceId: Int,
    /** Normalized control flags by channel, starting with channel 0 (master). */
    val controls: List<Int>,
    /** Original bmaControls, including UAC2/3 two-bit access fields. */
    val rawControls: List<Int> = controls,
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
    /** bFormatType in the Type I descriptor. UAC3 uses bmFormats instead. */
    val formatType: Int? = null,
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
    /** AudioStreaming bInterfaceProtocol. Zero is a real value. */
    val protocol: Int? = null,
    val terminalLink: Int = 0,
    val classEndpoint: UsbClassEndpoint? = null,
    /** Only explicit UAC1 sync pairs on this exact AS alternate may steer playback. */
    val synchAddress: Int = 0,
    val feedbackAttributes: Int = 0,
    val feedbackRefresh: Int = 0,
    val feedbackSynchAddress: Int = -1,
    val declaredEndpointCount: Int = 0,
    val isoEndpointCount: Int = 0,
)

data class UsbAudioControl(
    val version: Int,
    val category: Int,
    val terminals: List<UsbAudioTerminal>,
    val featureUnits: List<UsbAudioFeatureUnit>,
    val clockSources: List<Int> = emptyList(),
    /** AudioControl bInterfaceProtocol, when an AC interface was present. */
    val protocol: Int? = null,
    /** Raw AC header version. UAC3 identifies itself by protocol instead. */
    val bcdADC: Int? = null,
    /** Only a single, unambiguous AC interface can address an entity. */
    val interfaceNumber: Int = -1,
)

data class UsbAudioDescriptorSet(
    val control: UsbAudioControl? = null,
    val streams: List<UsbAudioStream> = emptyList(),
    val device: UsbDeviceDescriptor? = null,
    val configurations: List<UsbConfigurationDescriptor> = emptyList(),
    val interfaces: List<UsbInterfaceDescriptor> = emptyList(),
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
    private const val DESC_DEVICE = 0x01
    private const val DESC_CONFIGURATION = 0x02
    private const val DESC_INTERFACE = 0x04
    private const val DESC_ENDPOINT = 0x05
    private const val DESC_CS_INTERFACE = 0x24
    private const val DESC_CS_ENDPOINT = 0x25
    private const val DESC_SS_ENDPOINT_COMPANION = 0x30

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
    private const val AS_FORMAT_TYPE_OR_VALID_FREQ_RANGE = 0x02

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
        var device: UsbDeviceDescriptor? = null
        val configurations = mutableListOf<UsbConfigurationDescriptor>()
        val interfaces = mutableListOf<UsbInterfaceDescriptor>()
        var version = 0
        var category = 0
        var controlProtocol: Int? = null
        var bcdADC: Int? = null
        val terminals = mutableListOf<UsbAudioTerminal>()
        val featureUnits = mutableListOf<UsbAudioFeatureUnit>()
        val clockSources = mutableListOf<Int>()
        val streams = mutableListOf<UsbAudioStream>()
        // UAC3 references channel clusters by ID from both terminals and AS headers.
        val clusterChannels = mutableMapOf<Int, Int>()
        var scan = 0
        while (scan + 8 <= raw.size) {
            val length = raw[scan].toInt() and 0xff
            if (length !in 2..(raw.size - scan)) break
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
        var streamProtocol = 0
        var declaredEndpointCount = 0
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
        val classEndpoints = mutableMapOf<Int, UsbClassEndpoint>()
        var pendingEndpoint: Int? = null

        fun flushStream() {
            if (!inStreaming || formats.isEmpty() || endpoints.isEmpty()) {
                endpoints.clear()
                return
            }
            // An IN data endpoint can be capture. Only usage 1 or a matching
            // UAC1 bSynchAddress identifies an explicit feedback endpoint.
            val endpoint = endpoints.firstOrNull { it[2].toInt() and 0x80 == 0 && it[3].toInt() and 0x30 == 0 }
                ?: endpoints.firstOrNull { it[3].toInt() and 0x10 == 0 }
                ?: return
            val isOut = endpoint[2].toInt() and 0x80 == 0
            val syncAddress = if (version == 0x0100 && endpoint.size >= 9) endpoint[8].toInt() and 0xff else 0
            val feedback = if (!isOut) null else endpoints.firstOrNull { fb ->
                val address = fb[2].toInt() and 0xff
                address and 0x80 != 0 && (fb[3].toInt() and 0x30 == 0x10 || address == syncAddress)
            }
            val isoCount = endpoints.size
            endpoints.clear()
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
                feedbackMaxPacketSize = feedback?.let { le16(it, 4) } ?: 0,
                synchAddress = syncAddress,
                feedbackAttributes = feedback?.let { it[3].toInt() and 0xff } ?: 0,
                feedbackRefresh = feedback?.getOrNull(7)?.toInt()?.and(0xff) ?: 0,
                feedbackSynchAddress = feedback?.getOrNull(8)?.toInt()?.and(0xff) ?: -1,
                declaredEndpointCount = declaredEndpointCount,
                isoEndpointCount = isoCount,
                feedbackInterval = feedback?.let { it[6].toInt() and 0xff } ?: 0,
                protocol = streamProtocol,
                terminalLink = streamTerminalLink,
                classEndpoint = classEndpoints[endpoint[2].toInt() and 0xff],
            )
        }

        var i = 0
        while (i + 2 <= raw.size) {
            val length = raw[i].toInt() and 0xff
            if (length !in 2..(raw.size - i)) break
            val type = raw[i + 1].toInt() and 0xff
            val d = raw.copyOfRange(i, i + length)
            if (type != DESC_CS_ENDPOINT && type != DESC_SS_ENDPOINT_COMPANION) pendingEndpoint = null
            when (type) {
                DESC_DEVICE -> if (i == 0 && length >= 18) {
                    device = UsbDeviceDescriptor(
                        bcdUSB = le16(d, 2), maxPacketSize0 = d[7].toInt() and 0xff,
                        vendorId = le16(d, 8), productId = le16(d, 10),
                        configurationCount = d[17].toInt() and 0xff,
                    )
                }
                DESC_CONFIGURATION -> {
                    if (length < 9) break
                    flushStream()
                    inStreaming = false
                    inControl = false
                    configurations += UsbConfigurationDescriptor(
                        value = d[5].toInt() and 0xff, attributes = d[7].toInt() and 0xff,
                        maxPower = d[8].toInt() and 0xff,
                    )
                }
                DESC_INTERFACE -> {
                    if (d.size < 9) break
                    flushStream()
                    formats.clear()
                    endpoints.clear()
                    classEndpoints.clear()
                    streamChannels = 0
                    streamTerminalLink = 0
                    val interfaceClass = d[5].toInt() and 0xff
                    val subClass = d[6].toInt() and 0xff
                    val protocol = d[7].toInt() and 0xff
                    streamInterface = d[2].toInt() and 0xff
                    altSetting = d[3].toInt() and 0xff
                    declaredEndpointCount = d[4].toInt() and 0xff
                    interfaces += UsbInterfaceDescriptor(streamInterface, altSetting, interfaceClass, subClass, protocol)
                    val audio = interfaceClass == CLASS_AUDIO
                    inControl = audio && subClass == SUBCLASS_AUDIOCONTROL
                    inStreaming = audio && subClass == SUBCLASS_AUDIOSTREAMING
                    if (inControl) controlProtocol = protocol
                    if (inStreaming) {
                        streamProtocol = protocol
                        formatTag = 0
                    }
                    // Protocol 0x00 is common on UAC1, but is also seen on
                    // interfaces with a valid UAC2 header. Never downgrade it.
                    if (inControl || inStreaming) when {
                        protocol == 0x30 -> version = 0x0300
                        protocol == 0x20 && bcdADC == null && version != 0x0300 -> version = 0x0200
                    }
                }
                DESC_ENDPOINT -> if (inStreaming && d.size >= 7 && (d[3].toInt() and 0x03) == 0x01) {
                    // Isochronous endpoint (data and/or feedback): the only
                    // transfer type audio streaming uses.
                    endpoints += d
                    pendingEndpoint = d[2].toInt() and 0xff
                }
                DESC_CS_ENDPOINT -> {
                    // A feedback endpoint has its own address. Never replace the
                    // data endpoint's controls with another endpoint's fields.
                    val address = pendingEndpoint
                    pendingEndpoint = null
                    if (address != null && length >= 3 && d[2].toInt() == 1) {
                        // UAC2 adds bmControls before bLockDelayUnits. UAC3
                        // replaces bmAttributes altogether with a 32-bit mask.
                        val units = when (version) { 0x0100 -> 4; 0x0200 -> 5; else -> null }
                        if (units != null && length >= units + 3) {
                            classEndpoints[address] = UsbClassEndpoint(
                                d[3].toInt() and 0xff, d[units].toInt() and 0xff, le16(d, units + 1),
                            )
                        }
                    }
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
                            if (d.size >= 16 && d[5].toInt() == 1 && d[6].toInt() and 1 != 0) {
                                streamChannels = d[10].toInt() and 0xff
                            }
                        } else if (d.size >= 7) {
                            formatTag = le16(d, 5) // bTerminalLink[3] bDelay[4] wFormatTag[5..6]
                        }
                    }
                    AS_FORMAT_TYPE_OR_VALID_FREQ_RANGE -> if (version == 0x0300) {
                        if (d.size >= 11 && formats.isNotEmpty()) {
                            val range = le32(d, 3).toInt()..le32(d, 7).toInt()
                            if (range.first > 0 && range.last >= range.first) {
                                for (idx in formats.indices) formats[idx] = formats[idx].copy(
                                    sampleRateRanges = formats[idx].sampleRateRanges + listOf(range),
                                )
                            }
                        }
                    } else if (d.size >= 6 && d[3].toInt() == 1) { // Type I
                        val format = if (version == 0x0200) {
                            val subslot = d[4].toInt() and 0xff
                            val bits = d[5].toInt() and 0xff
                            if (streamChannels > 0 && subslot in 1..4 && bits in 1..(8 * subslot)) {
                                UsbAudioFormat(streamChannels, subslot, bits, formatType = 1)
                            } else null
                        } else if (version == 0x0100 || streamProtocol == 0) parseUac1Format(d) else null
                        if (format != null) {
                            // Without a usable AC header, require a complete UAC1
                            // format before inferring the version from protocol 0.
                            if (version == 0) version = 0x0100
                            formats += format
                        }
                    }
                } else if (d.size >= 3 && inControl) when (d[2].toInt() and 0xff) {
                    AC_HEADER -> if (version == 0x0300) {
                        // UAC3 carries bCategory then wTotalLength, no bcdADC.
                        if (d.size >= 10) category = d[3].toInt() and 0xff
                    } else if (d.size >= 8) {
                        val adc = le16(d, 3)
                        if ((adc == 0x0100 && d.size >= 8 + (d[7].toInt() and 0xff)) ||
                            (adc == 0x0200 && d.size >= 9)) {
                            bcdADC = adc
                            version = adc
                            category = if (adc == 0x0200) d[5].toInt() and 0xff else 0
                        }
                    }
                    AC_INPUT_TERMINAL -> {
                        // UAC1: id[3] type[4..5] assoc[6] channels[7]
                        // UAC2: id[3] type[4..5] assoc[6] cSourceId[7] channels[8]
                        val needed = when (version) { 0x0300 -> 20; 0x0200 -> 17; else -> 12 }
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
                    AC_OUTPUT_TERMINAL -> {
                        val needed = when (version) { 0x0300 -> 19; 0x0200 -> 12; else -> 9 }
                        if (d.size >= needed) terminals += UsbAudioTerminal(
                            id = d[3].toInt() and 0xff,
                            type = le16(d, 4),
                            channels = 0,
                            direction = UsbAudioTerminal.Direction.OUTPUT,
                            clockSourceId = if (version >= 0x0200) d[8].toInt() and 0xff else 0,
                            sourceId = d[7].toInt() and 0xff,
                        )
                    }
                    AC_FEATURE_UNIT, AC3_FEATURE_UNIT -> {
                        val expected = if (version == 0x0300) AC3_FEATURE_UNIT else AC_FEATURE_UNIT
                        if (d[2].toInt() == expected) parseFeatureUnit(d, version)?.let { featureUnits += it }
                    }
                    AC_CLOCK_SOURCE -> if (version == 0x0200 && d.size >= 8) clockSources += d[3].toInt() and 0xff
                    AC3_CLOCK_SOURCE -> if (version == 0x0300 && d.size >= 12) clockSources += d[3].toInt() and 0xff
                }
            }
            i += length
        }
        flushStream()

        val control = if (version != 0 || terminals.isNotEmpty() || featureUnits.isNotEmpty() || clockSources.isNotEmpty()) {
            val ac = interfaces.singleOrNull { it.interfaceClass == CLASS_AUDIO && it.subclass == SUBCLASS_AUDIOCONTROL }
            UsbAudioControl(version, category, terminals, featureUnits, clockSources, controlProtocol, bcdADC, ac?.number ?: -1)
        } else null
        return UsbAudioDescriptorSet(control, streams, device, configurations, interfaces)
    }

    private fun parseUac1Format(d: ByteArray): UsbAudioFormat? {
        if (d.size < 8) return null
        val channels = d[4].toInt() and 0xff
        val subslot = d[5].toInt() and 0xff
        val bits = d[6].toInt() and 0xff
        if (channels == 0 || subslot !in 1..4 || bits !in 1..(subslot * 8)) return null
        val count = d[7].toInt() and 0xff
        if (count == 0) {
            // Continuous rates are two 24-bit frequencies, low then high.
            if (d.size < 14) return null
            val min = le24(d, 8)
            val max = le24(d, 11)
            if (min == 0 || max < min) return null
            return UsbAudioFormat(channels, subslot, bits, minRate = min, maxRate = max, formatType = 1)
        }
        if (d.size < 8 + count * 3) return null
        val rates = List(count) { le24(d, 8 + it * 3) }
        if (0 in rates) return null
        return UsbAudioFormat(channels, subslot, bits, rates.distinct().sorted(), formatType = 1)
    }

    private fun parseFeatureUnit(d: ByteArray, version: Int): UsbAudioFeatureUnit? {
        // UAC1 includes bControlSize. UAC2 and UAC3 use 32-bit control groups.
        val first = if (version >= 0x0200) 5 else 6
        if (d.size < first) return null
        val size = if (version >= 0x0200) 4 else d[5].toInt() and 0xff
        // iFeature (UAC1/2) and wFeatureDescrStr (UAC3) aren't channel masks.
        val end = d.size - if (version == 0x0300) 2 else 1
        if (size !in 1..4 || end <= first || (end - first) % size != 0) return null
        val raw = (first until end step size).map { offset ->
            var value = 0
            for (n in 0 until size) value = value or ((d[offset + n].toInt() and 0xff) shl (8 * n))
            value
        }
        val controls = if (version < 0x0200) raw else raw.map { value ->
            // The low bit of each UAC2/3 access pair indicates readable support.
            (if (value and 1 != 0) UsbAudioFeatureUnit.MUTE else 0) or
                (if (value and 4 != 0) UsbAudioFeatureUnit.VOLUME else 0)
        }
        return UsbAudioFeatureUnit(d[3].toInt() and 0xff, d[4].toInt() and 0xff, controls, raw)
    }

    private fun rawU64(bytes: ByteArray, at: Int): Long {
        var value = 0L
        for (n in 0 until 8) value = value or ((bytes[at + n].toLong() and 0xff) shl (n * 8))
        return value
    }
}
