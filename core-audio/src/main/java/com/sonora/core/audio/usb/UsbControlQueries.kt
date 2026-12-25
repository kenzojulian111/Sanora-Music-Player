package com.sonora.core.audio.usb

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** USB class reads used during the silent test. No host-to-device request is representable. */
internal data class UsbControlRead(
    val type: Int,
    val request: Int,
    val value: Int,
    val index: Int,
    val length: Int,
) {
    init {
        require(type == 0xA1 || type == 0xA2) { "Expected a class IN request" }
        require(request in 0x81..0x84 || request == 0x01 || request == 0x02)
        require(value in 0..0xffff && index in 0..0xffff && length in 1..0xffff)
    }
}

internal object UsbControlQueries {
    private const val MAX_CLOCK_RANGES = 64

    fun uac1Current(endpoint: Int): UsbControlRead {
        require(endpoint in 1..15) { "Expected a playback OUT endpoint" }
        return UsbControlRead(0xA2, 0x81, 0x0100, endpoint, 3)
    }

    fun uac2Current(controlInterface: Int, clockId: Int) =
        UsbControlRead(0xA1, 0x01, 0x0100, entityIndex(controlInterface, clockId), 4)

    private fun entityIndex(controlInterface: Int, id: Int): Int {
        require(controlInterface in 0..255 && id in 1..255) { "Invalid AC interface or entity ID" }
        return (id shl 8) or controlInterface
    }

    fun uac1Rate(endpoint: Int, formats: List<UsbAudioFormat> = emptyList(), read: (UsbControlRead) -> ByteArray): String {
        val label = "EP 0x${endpoint.hex()} GET_CUR"
        val data = uac1Current(endpoint).readExact(label, read)
        val hz = data.u16() or ((data.get().toInt() and 0xff) shl 16)
        check(hz > 0) { "$label returned 0 Hz" }
        val result = "$label = $hz Hz [${data.raw()}]"
        check(formats.isEmpty() || formats.any { it.accepts(hz) }) { "$result outside descriptor rates" }
        return result
    }

    /** Only channel zero is queried, and only when the master mask advertises the corresponding control. */
    fun uac1Feature(controlInterface: Int, unit: UsbAudioFeatureUnit, read: (UsbControlRead) -> ByteArray): String =
        buildString { appendUac1Feature(this, controlInterface, unit, read) }

    // Leave successfully read controls in the session report even if a subsequent control stalls.
    fun appendUac1Feature(log: StringBuilder, controlInterface: Int, unit: UsbAudioFeatureUnit,
                          read: (UsbControlRead) -> ByteArray) {
        appendUac1Feature(log, controlInterface, unit, readRange = true, read = read)
    }

    /** Returns the signed master volume in 1/256 dB when present. */
    fun appendUac1Feature(log: StringBuilder, controlInterface: Int, unit: UsbAudioFeatureUnit,
                          readRange: Boolean, read: (UsbControlRead) -> ByteArray): Int? {
        val index = entityIndex(controlInterface, unit.id)
        val master = unit.controls.firstOrNull() ?: 0
        with(log) {
            append("FU ${unit.id} master CN=0x00 · IF $controlInterface")
            if (master and UsbAudioFeatureUnit.MUTE != 0) {
                val data = UsbControlRead(0xA1, 0x81, 0x0100, index, 1).readExact("Mute GET_CUR", read)
                val mute = data.get().toInt() and 0xff
                check(mute in 0..1) { "Invalid mute GET_CUR [$mute]" }
                append("\nMute GET_CUR = ${mute == 1} [${data.raw()}]")
            } else append("\nNo master mute control")
            if (master and UsbAudioFeatureUnit.VOLUME != 0) {
                fun volume(request: Int, name: String): Int {
                    val data = UsbControlRead(0xA1, request, 0x0200, index, 2).readExact("Volume $name", read)
                    val raw = data.short.toInt()
                    val db = if (raw == Short.MIN_VALUE.toInt()) "−∞" else (raw / 256.0).toString()
                    append("\nVolume $name = $db dB (raw=$raw) [${data.raw()}]")
                    return raw
                }
                val current = volume(0x81, "GET_CUR")
                if (!readRange) return current
                val min = volume(0x82, "GET_MIN")
                val max = volume(0x83, "GET_MAX")
                val res = volume(0x84, "GET_RES")
                check(min <= max && res > 0 && (current == Short.MIN_VALUE.toInt() || current in min..max)) {
                    "Invalid FU volume values"
                }
                return current
            } else append("\nNo master volume control")
        }
        return null
    }

    /** UAC2 encodes direction in bmRequestType. CUR and RANGE use the same wValue/wIndex. */
    fun uac2Clock(controlInterface: Int, clockId: Int, read: (UsbControlRead) -> ByteArray): String {
        val cur = uac2Current(controlInterface, clockId)
        val data = cur.readExact("Clock CUR", read)
        val hz = data.u32()
        check(hz > 0) { "Clock CUR returned 0 Hz" }
        val range = cur.copy(request = 0x02, length = 2)
        val count = range.readExact("Clock RANGE header", read).u16()
        check(count in 1..MAX_CLOCK_RANGES) { "Unsupported clock RANGE count $count" }
        val ranges = range.copy(length = 2 + 12 * count).readExact("Clock RANGE", read)
        check(ranges.u16() == count) { "Clock RANGE count changed during query" }
        return buildString {
            append("Clock Source $clockId · IF $controlInterface · CUR = $hz Hz [${data.raw()}]")
            repeat(count) { i ->
                val min = ranges.u32()
                val max = ranges.u32()
                val res = ranges.u32()
                check(min > 0 && max >= min) { "Invalid clock RANGE $min..$max Hz" }
                append("\nRANGE ${i + 1}/$count = $min..$max Hz · RES = $res Hz")
            }
            append("\nRANGE raw [${ranges.raw()}]")
        }
    }

    private fun UsbControlRead.readExact(label: String, read: (UsbControlRead) -> ByteArray): ByteBuffer {
        val bytes = read(this)
        check(bytes.size == length) { "$label returned ${bytes.size}/$length bytes" }
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun ByteBuffer.u16() = short.toInt() and 0xffff
    private fun ByteBuffer.u32() = int.toLong() and 0xffff_ffffL
    private fun Int.hex() = toString(16).uppercase().padStart(2, '0')
    private fun ByteBuffer.raw() = array().joinToString(" ") { (it.toInt() and 0xff).hex() }
}
