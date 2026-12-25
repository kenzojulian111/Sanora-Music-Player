package com.sonora.core.audio.dsd

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * DSD container support (Phase 3 foundation).
 *
 * DSF and DFF both carry a 1-bit DSD stream but differ in endianness, channel
 * layout and bit order:
 *  - DSF (Sony): little-endian chunk sizes, data stored in per-channel blocks,
 *    bits LSB-first.
 *  - DFF (Philips DSDIFF): big-endian chunk sizes, bytes interleaved per
 *    channel, bits MSB-first.
 *
 * [DopPacker] wraps the normalised MSB-first DSD bits into DoP (DSD over PCM):
 * each 24-bit PCM word carries an 8-bit marker (0x05/0xFA alternating) and 16
 * DSD bits. DoP is ordinary PCM, so the existing exact-rate output path can
 * carry it: DSD64 becomes 176.4 kHz 24-bit, DSD128 352.8 kHz, and so on. The
 * DAC must support that exact rate; SONORA never resamples to make it fit.
 */
data class DsdInfo(
    val sampleRate: Int,
    val channels: Int,
    /** 1 = 1 bit per sample, 8 = one byte per sample (DSF only). */
    val bitsPerSample: Int,
    val isDsf: Boolean,
    val dataOffset: Long,
    val dataLength: Long,
    /** DSF only: bytes per channel inside one interleaved data block. */
    val blockSizePerChannel: Int = 0,
) {
    /** PCM rate a DoP carrier needs for this DSD rate (16 DSD bits per word). */
    val dopCarrierRate: Int get() = sampleRate / 16
    val valid: Boolean get() = sampleRate in SUPPORTED_DSD_RATES && channels in 1..2 && dataLength >= 0 &&
        dataOffset >= 0 && (!isDsf || bitsPerSample == 1 && blockSizePerChannel > 0)

    companion object {
        /** DSD64 through DSD512 rates used by consumer audio files and DACs. */
        val SUPPORTED_DSD_RATES = setOf(2_822_400, 5_644_800, 11_289_600, 22_579_200)
    }
}

object DsdHeader {
    private fun le64(b: ByteArray, i: Int) = ByteBuffer.wrap(b, i, 8).order(ByteOrder.LITTLE_ENDIAN).long
    private fun le32(b: ByteArray, i: Int) = ByteBuffer.wrap(b, i, 4).order(ByteOrder.LITTLE_ENDIAN).int
    private fun be64(b: ByteArray, i: Int) = ByteBuffer.wrap(b, i, 8).order(ByteOrder.BIG_ENDIAN).long
    private fun be32(b: ByteArray, i: Int) = ByteBuffer.wrap(b, i, 4).order(ByteOrder.BIG_ENDIAN).int
    private fun tag(b: ByteArray, i: Int) = String(b, i, 4, Charsets.US_ASCII)

    /** Parses the leading bytes (a few KiB is enough) of a .dsf or .dff file. */
    fun parse(bytes: ByteArray): DsdInfo? = when {
        bytes.size >= 92 && tag(bytes, 0) == "DSD " -> parseDsf(bytes)
        bytes.size >= 16 && tag(bytes, 0) == "FRM8" && tag(bytes, 12) == "DSD " -> parseDff(bytes)
        else -> null
    }

    private fun parseDsf(b: ByteArray): DsdInfo? {
        if (tag(b, 28) != "fmt ") return null
        val channels = le32(b, 52)
        val rate = le32(b, 56)
        val bits = le32(b, 60)
        val block = le32(b, 72)
        if (tag(b, 80) != "data") return null
        val length = le64(b, 84)
        // DSF layout: 28-byte DSD chunk + 52-byte fmt chunk = 80, but the
        // "data" chunk header sits at 80..92. Data starts at 92, however the
        // chunk may be preceded by extra metadata chunks; the header buffer
        // only carries the first KiB, so scan to the file's own size if the
        // declared length is unusable — never invent a truncated length.
        return DsdInfo(rate, channels, bits, isDsf = true, dataOffset = 92,
            dataLength = if (length > 0) length else 0L, blockSizePerChannel = block)
    }

    private fun parseDff(b: ByteArray): DsdInfo? {
        var channels = 0
        var rate = 0
        var dataOffset = -1L
        var dataLength = 0L
        var i = 16
        // Walk top-level chunks; PROP nests SND  which nests FS, CHNL, CMPR, DSD.
        while (i + 12 <= b.size) {
            val id = tag(b, i)
            val size = be64(b, i + 4)
            val body = i + 12
            when (id) {
                "PROP" -> {
                    if (body + 4 <= b.size && tag(b, body) == "SND ") {
                        var j = body + 4
                        while (j + 12 <= b.size) {
                            val sub = tag(b, j)
                            val subSize = be64(b, j + 4).toInt()
                            val at = j + 12
                            when (sub) {
                                "FS  " -> if (at + 4 <= b.size) rate = be32(b, at)
                                "CHNL" -> if (at + 2 <= b.size) channels = (b[at].toInt() and 0xff) shl 8 or (b[at + 1].toInt() and 0xff)
                                "DSD " -> { dataOffset = at.toLong(); dataLength = subSize.toLong() }
                            }
                            j = at + subSize + (subSize and 1)
                        }
                    }
                }
                "DSD " -> { dataOffset = body.toLong(); dataLength = size }
            }
            if (size <= 0 || size > Int.MAX_VALUE) break
            i = body + size.toInt() + (size.toInt() and 1)
        }
        if (dataOffset < 0) return null
        return DsdInfo(rate, channels, bitsPerSample = 1, isDsf = false, dataOffset = dataOffset, dataLength = dataLength)
    }
}

/** Random-access source for a DSD data chunk (file, SAF document, or HTTP range). */
fun interface DsdByteSource {
    /** Reads up to [length] bytes at an absolute file offset. */
    fun readAt(offset: Long, length: Int): ByteArray
}

/**
 * Demultiplexes DSD container layout to interleaved, MSB-first channel bytes.
 * DSF stores fixed-size channel blocks and LSB-first bits; DFF stores bytes
 * interleaved by channel and already MSB-first.
 */
class DsdDemuxer(private val info: DsdInfo, private val source: DsdByteSource) {
    init { require(info.valid) { "Invalid or unsupported DSD stream" } }

    /** [firstByte] is the byte index within each channel's DSD stream. */
    fun readInterleaved(firstByte: Long, byteCountPerChannel: Int): ByteArray {
        require(firstByte >= 0 && byteCountPerChannel >= 0)
        if (byteCountPerChannel == 0) return ByteArray(0)
        val output = ByteArray(byteCountPerChannel * info.channels)
        if (!info.isDsf) {
            val start = firstByte * info.channels
            val available = (info.dataLength - start).coerceAtLeast(0).coerceAtMost(byteCountPerChannel.toLong() * info.channels).toInt()
            val raw = source.readAt(info.dataOffset + start, available)
            for (n in 0 until minOf(byteCountPerChannel, raw.size / info.channels)) {
                for (channel in 0 until info.channels) output[n * info.channels + channel] = raw[n * info.channels + channel]
            }
        } else {
            for (channel in 0 until info.channels) {
                var n = 0
                while (n < byteCountPerChannel) {
                    val sampleByte = firstByte + n
                    val inBlock = (sampleByte % info.blockSizePerChannel).toInt()
                    val count = minOf(byteCountPerChannel - n, info.blockSizePerChannel - inBlock)
                    val offset = info.dataOffset + (sampleByte / info.blockSizePerChannel) * info.blockSizePerChannel * info.channels +
                        channel * info.blockSizePerChannel + inBlock
                    val valid = (info.dataLength - (offset - info.dataOffset)).coerceAtLeast(0).coerceAtMost(count.toLong()).toInt()
                    val raw = if (valid > 0) source.readAt(offset, valid) else ByteArray(0)
                    for (j in raw.indices) output[(n + j) * info.channels + channel] = DopPacker.reverseBits(raw[j].toInt()).toByte()
                    n += count
                }
            }
        }
        return output
    }

    /** Converts normalized interleaved bytes into little-endian PCM24 DoP frames. */
    fun packDoP(firstByte: Long, frameCount: Int, packer: DopPacker = DopPacker(info.channels)): ByteArray {
        require(frameCount >= 0)
        val dsd = readInterleaved(firstByte, frameCount * 2)
        val output = ByteArray(frameCount * info.channels * 3)
        var at = 0
        repeat(frameCount) {
            val frame = packer.packFrame(dsd, at)
            frame.copyInto(output, it * frame.size)
            at += info.channels * 2
        }
        return output
    }
}

/**
 * Wraps a normalised MSB-first DSD stream into DoP frames.
 *
 * Feed one DSD byte per channel; whenever every channel has two bytes ready a
 * new interleaved 24-bit PCM frame is emitted. Markers alternate 0x05/0xFA per
 * 24-bit word, as the DoP specification requires.
 */
class DopPacker(private val channels: Int) {
    init { require(channels in 1..8) { "Unsupported DoP channel count" } }
    private val pending = Array(channels) { ArrayDeque<Int>() }
    private var marker = 0x05

    /** Packs one interleaved pair of DSD bytes per channel into one DoP frame. */
    fun packFrame(dsd: ByteArray, offset: Int = 0): ByteArray {
        require(offset >= 0 && offset + channels * 2 <= dsd.size)
        val frame = ByteArray(channels * 3)
        val frameMarker = marker
        for (ch in 0 until channels) {
            val first = dsd[offset + ch].toInt() and 0xff
            val second = dsd[offset + channels + ch].toInt() and 0xff
            // DoP word little-endian (matches push()): low=second byte,
            // mid=first byte (earliest DSD byte), top=marker.
            frame[ch * 3] = second.toByte()
            frame[ch * 3 + 1] = first.toByte()
            frame[ch * 3 + 2] = frameMarker.toByte()
        }
        marker = if (marker == 0x05) 0xFA else 0x05
        return frame
    }

    /** Returns one interleaved 24-bit DoP frame, or null while it buffers. */
    fun push(channel: Int, dsdByte: Int): ByteArray? {
        require(channel in 0 until channels)
        pending[channel].addLast(dsdByte and 0xff)
        if (pending.any { it.size < 2 }) return null
        val frame = ByteArray(channels * 3)
        val frameMarker = marker
        for (ch in 0 until channels) {
            val hi = pending[ch].removeFirst()
            val lo = pending[ch].removeFirst()
            val word = (frameMarker shl 16) or (hi shl 8) or lo
            frame[ch * 3] = word.toByte()
            frame[ch * 3 + 1] = (word shr 8).toByte()
            frame[ch * 3 + 2] = (word shr 16).toByte()
        }
        marker = if (marker == 0x05) 0xFA else 0x05
        return frame
    }

    companion object {
        /** DSF stores bits LSB-first; DoP wants the earliest DSD bit MSB-first. */
        fun reverseBits(value: Int): Int {
            var v = value and 0xff
            v = ((v and 0xAA) ushr 1) or ((v and 0x55) shl 1)
            v = ((v and 0xCC) ushr 2) or ((v and 0x33) shl 2)
            v = ((v and 0xF0) ushr 4) or ((v and 0x0F) shl 4)
            return v
        }
    }
}
