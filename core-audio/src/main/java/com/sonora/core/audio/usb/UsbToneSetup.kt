package com.sonora.core.audio.usb

import java.util.concurrent.CancellationException

/** The only host-to-device class request allowed in U4. */
internal data class UsbRateWrite(val rateHz: Int = 48_000) {
    init { require(rateHz == 48_000) { "U4 requires 48000 Hz" } }

    val type = 0x22
    val request = 0x01
    val value = 0x0100
    val index = 0x0003
    val payload: ByteArray
        get() = byteArrayOf(rateHz.toByte(), (rateHz ushr 8).toByte(), (rateHz ushr 16).toByte())
}

/** U4 is restricted to the playback path measured during U2 and U3. */
internal object UsbToneSetup {
    private val playback = UsbAudioStream(
        interfaceNumber = 1, altSetting = 1, endpointAddress = 0x03,
        maxPacketSize = 384, interval = 1, synchronization = 2, usage = 0,
        formats = listOf(UsbAudioFormat(2, 2, 16, listOf(48_000), formatType = 1)),
        formatTag = 1, protocol = 0, terminalLink = 1,
        classEndpoint = UsbClassEndpoint(0x01, 1, 1), declaredEndpointCount = 1, isoEndpointCount = 1,
    )
    private val master = UsbAudioFeatureUnit(2, 1, listOf(3, 0, 0))

    fun validate(info: UsbAudioDeviceInfo): UsbProbeTarget {
        require(info.hasPermission) { "USB permission required" }
        val d = info.descriptors
        val device = requireNotNull(d.device) { "Missing USB device descriptor" }
        require(info.vendorId == 0x001F && info.productId == 0x0B21 &&
            device.vendorId == info.vendorId && device.productId == info.productId
        ) { "U4 requires AB13X 001F:0B21" }
        require(info.speed == UsbSpeed.FULL) { "U4 requires Full-Speed, measured ${info.speed.label}" }
        val ac = requireNotNull(d.control) { "Missing AudioControl descriptor" }
        require(ac.version == 0x0100 && ac.protocol == 0 && ac.interfaceNumber == 0 &&
            d.interfaces.singleOrNull { it.number == 0 } == UsbInterfaceDescriptor(0, 0, 1, 1, 0)
        ) { "Expected UAC1 AudioControl IF 0" }
        require(d.interfaces.filter { it.number == 1 } == listOf(
            UsbInterfaceDescriptor(1, 0, 1, 2, 0), UsbInterfaceDescriptor(1, 1, 1, 2, 0),
        ) && d.playbackStreams.singleOrNull() == playback) {
            "Expected AB13X IF 1 alt 0/1, EP 0x03 Adaptive 1 ms, stereo S16LE 48000 Hz"
        }
        val target = UsbProbeTarget.select(d)
        require(target.feature == master && ac.featureUnits.count { it.id == 2 } == 1 &&
            ac.terminals.singleOrNull { it.id == 1 }?.channels == 2 &&
            ac.terminals.singleOrNull { it.id == 3 } ==
                UsbAudioTerminal(3, 0x0301, 0, UsbAudioTerminal.Direction.OUTPUT, sourceId = 2)
        ) { "Expected AB13X playback IT 1 → FU 2 master → OT 3" }
        return target
    }

    /** Called after IF 1 alt=1. Never change hardware mute or volume, even when already muted. */
    fun configure(
        read: (UsbControlRead) -> ByteArray,
        writeRate: (UsbRateWrite) -> Int,
        report: StringBuilder,
    ) {
        fun <T> transfer(label: String, action: () -> T): T = try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = "$label failed · ${e.message}"
            if (report.isNotEmpty() && report.last() != '\n') report.appendLine()
            report.appendLine(message)
            throw IllegalStateException(message, e)
        }

        val set = "EP 0x03 SET_CUR 48000 Hz [80 BB 00]"
        transfer(set) {
            val written = writeRate(UsbRateWrite())
            check(written == 3) { "returned $written/3 bytes" }
        }
        report.appendLine("$set · OK")
        report.appendLine(transfer("EP 0x03 GET_CUR") {
            UsbControlQueries.uac1Rate(playback.endpointAddress, playback.formats, read)
        })
        transfer("FU 2 master GET_CUR") {
            val volume = UsbControlQueries.appendUac1Feature(report, 0, master, readRange = false, read = read)
            report.appendLine()
            check(volume != null && volume <= 0) { "Expected AB13X hardware volume at or below 0 dB" }
        }
    }
}
