package com.sonora.core.audio.dsd

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DsdSupportTest {
    private fun le32(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun le64(v: Long) = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()
    private fun be32(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v).array()
    private fun be64(v: Long) = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(v).array()
    private fun chunk(id: String, body: ByteArray): ByteArray {
        val padded = body.size + (body.size and 1)
        val out = ByteArray(12 + padded)
        id.toByteArray(Charsets.US_ASCII).copyInto(out, 0)
        be64(body.size.toLong()).copyInto(out, 4)
        body.copyInto(out, 12)
        return out
    }

    /** Minimal DSF header: fmt chunk (stereo, 2.8224 MHz, 1-bit) + 8 data bytes. */
    private val dsf = run {
        val fmt = ByteArray(40)
        le32(1).copyInto(fmt, 0) // format version
        le32(0).copyInto(fmt, 4) // format id
        le32(2).copyInto(fmt, 8) // channel type
        le32(2).copyInto(fmt, 12) // channels
        le32(2_822_400).copyInto(fmt, 16) // sampling frequency
        le32(1).copyInto(fmt, 20) // bits per sample
        le64(1_000_000L).copyInto(fmt, 24) // sample count
        le32(4).copyInto(fmt, 32) // block size per channel
        "DSD ".toByteArray() + le64(28) + le64(0) + le64(0) +
            "fmt ".toByteArray() + le64(52) + fmt +
            "data".toByteArray() + le64(8) + ByteArray(8)
    }

    /** Minimal DFF: FRM8 > PROP > SND  with FS, CHNL and a DSD data chunk. */
    private val dff = run {
        val snd = "SND ".toByteArray() +
            chunk("FS  ", be32(2_822_400)) +
            chunk("CHNL", byteArrayOf(0, 2) + "SLFT".toByteArray() + "SRGT".toByteArray()) +
            chunk("DSD ", ByteArray(8))
        val body = "DSD ".toByteArray() + chunk("PROP", snd)
        "FRM8".toByteArray() + be64(body.size.toLong()) + body
    }

    @Test fun parsesDsfHeader() {
        val info = DsdHeader.parse(dsf)
        assertNotNull(info)
        info!!
        assertTrue(info.isDsf)
        assertEquals(2_822_400, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(1, info.bitsPerSample)
        assertEquals(92L, info.dataOffset)
        assertEquals(8L, info.dataLength)
        assertEquals(4, info.blockSizePerChannel)
        assertEquals(176_400, info.dopCarrierRate)
        assertTrue(info.valid)
    }

    @Test fun parsesDffHeader() {
        val info = DsdHeader.parse(dff)
        assertNotNull(info)
        info!!
        assertFalse(info.isDsf)
        assertEquals(2_822_400, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(8L, info.dataLength)
        assertEquals(176_400, info.dopCarrierRate)
    }

    @Test fun rejectsUnknownOrTruncatedHeaders() {
        assertNull(DsdHeader.parse(ByteArray(0)))
        assertNull(DsdHeader.parse("RIFF....WAVE".toByteArray()))
        assertNull(DsdHeader.parse(dsf.copyOfRange(0, 40)))
    }

    @Test fun dopWrapsTwoDsfBytesPerChannelWithAlternatingMarkers() {
        val packer = DopPacker(2)
        val frames = mutableListOf<ByteArray>()
        val left = intArrayOf(0xAA, 0xBB, 0xCC, 0xDD)
        val right = intArrayOf(0x11, 0x22, 0x33, 0x44)
        for (i in left.indices) {
            packer.push(0, left[i])?.let(frames::add)
            packer.push(1, right[i])?.let(frames::add)
        }
        assertEquals(2, frames.size)
        // One marker value is shared by all channels in a frame and alternates per frame.
        assertArrayEquals(byteArrayOf(0xBB.toByte(), 0xAA.toByte(), 0x05, 0x22, 0x11, 0x05), frames[0])
        assertArrayEquals(byteArrayOf(0xDD.toByte(), 0xCC.toByte(), 0xFA.toByte(), 0x44, 0x33, 0xFA.toByte()), frames[1])
    }

    @Test fun reversesDsfBitOrder() {
        assertEquals(0x80, DopPacker.reverseBits(0x01))
        assertEquals(0x0F, DopPacker.reverseBits(0xF0))
        assertEquals(0xA5, DopPacker.reverseBits(0xA5))
    }

    @Test fun demuxesAndNormalizesDsfChannelBlocksBeforePackingDoP() {
        val data = dsf.copyOf()
        // DSF blocks store all bytes for channel 0, then channel 1; bits are LSB-first.
        byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x80.toByte(), 0x40, 0x20, 0x10).copyInto(data, 92)
        val info = DsdHeader.parse(data)!!
        val demux = DsdDemuxer(info) { offset, length ->
            data.copyOfRange(offset.toInt(), offset.toInt() + length)
        }
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x01, 0x40, 0x02), demux.readInterleaved(0, 2))
        assertArrayEquals(byteArrayOf(0x40, 0x80.toByte(), 0x05, 0x02, 0x01, 0x05), demux.packDoP(0, 1))
    }

    @Test fun demuxesDffInterleavedBytesWithoutBitReversal() {
        val data = dff.copyOf()
        // DFF channel-interleaved DSD bytes begin at the final DSD chunk body.
        byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x00).copyInto(data, data.size - 8)
        val info = DsdHeader.parse(data)!!
        val demux = DsdDemuxer(info) { offset, length ->
            data.copyOfRange(offset.toInt(), offset.toInt() + length)
        }
        assertArrayEquals(byteArrayOf(0x11, 0x22, 0x33, 0x44), demux.readInterleaved(0, 2))
        assertArrayEquals(byteArrayOf(0x33, 0x11, 0x05, 0x44, 0x22, 0x05), demux.packDoP(0, 1))
    }
}
