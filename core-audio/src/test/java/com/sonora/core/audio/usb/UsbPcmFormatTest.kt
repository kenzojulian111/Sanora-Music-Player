package com.sonora.core.audio.usb

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbPcmFormatTest {
    private val descriptors = UsbAudioDescriptorParser.parse(ab13xDescriptors())
    private val stream = descriptors.playbackStreams.single()
    private val format = stream.formats.single()

    @Test fun onlyTheFourSupportedSubslotAndPrecisionPairsPassRateSelection() {
        assertEquals(UsbPcmFormat.S16LE, UsbPcmFormat.from(format))
        val supported = mapOf(
            (2 to 16) to UsbPcmFormat.S16LE,
            (3 to 24) to UsbPcmFormat.S24_3LE,
            (4 to 24) to UsbPcmFormat.S24_IN_32_LE,
            (4 to 32) to UsbPcmFormat.S32LE,
        )
        for (bytes in 0..5) for (bits in 0..33) {
            val synthetic = format.copy(subslotSize = bytes, bitResolution = bits)
            val expected = supported[bytes to bits]
            assertEquals(expected, UsbPcmFormat.from(synthetic))
            val out = stream.copy(formats = listOf(synthetic))
            val info = UsbAudioDeviceInfo(7, 0x001F, 0x0B21, null, null, null, true,
                descriptors.copy(streams = listOf(out)), UsbSpeed.FULL)
            assertEquals(expected != null, UsbRatePlan.supports(info, 48_000))
        }
    }

    // Independent JVM reference for the native signed PCM packing tests. Never used by playback.
    private val UsbPcmFormat.scale: Long get() = 1L shl (bitResolution - 1)

    private fun pack(pcm: UsbPcmFormat, sample: Double): ByteArray {
        val value = if (sample.isFinite()) sample.coerceIn(-1.0, 1.0) else 0.0
        val magnitude = (abs(value) * pcm.scale).roundToLong()
        val signed = if (value < 0) -magnitude else magnitude.coerceAtMost(pcm.scale - 1)
        val slot = signed shl pcm.paddingBits
        return ByteArray(pcm.subslotSize) { (slot ushr (8 * it)).toByte() }
    }

    private fun unpack(pcm: UsbPcmFormat, bytes: ByteArray): Int {
        val slot = bytes.foldRight(0) { byte, word -> (word shl 8) or (byte.toInt() and 0xff) }
        return (slot shl (32 - 8 * bytes.size)) shr (32 - pcm.bitResolution)
    }

    @Test fun littleEndianKnownWordsAndNegativeValuesUseTheCorrectPaddingByte() {
        fun vector(pcm: UsbPcmFormat, code: Int, vararg wire: Int) {
            val bytes = ByteArray(wire.size) { wire[it].toByte() }
            assertArrayEquals(bytes, pack(pcm, code.toDouble() / pcm.scale))
            assertEquals(code, unpack(pcm, bytes))
        }
        vector(UsbPcmFormat.S16LE, 0x1234, 0x34, 0x12)
        vector(UsbPcmFormat.S16LE, -0x1234, 0xCC, 0xED)
        vector(UsbPcmFormat.S24_3LE, 0x123456, 0x56, 0x34, 0x12)
        vector(UsbPcmFormat.S24_3LE, -0x123456, 0xAA, 0xCB, 0xED)
        vector(UsbPcmFormat.S24_IN_32_LE, 0x123456, 0, 0x56, 0x34, 0x12)
        vector(UsbPcmFormat.S24_IN_32_LE, -0x123456, 0, 0xAA, 0xCB, 0xED)
        vector(UsbPcmFormat.S32LE, 0x12345678, 0x78, 0x56, 0x34, 0x12)
        vector(UsbPcmFormat.S32LE, -0x12345678, 0x88, 0xA9, 0xCB, 0xED)
    }

    @Test fun signedLimitsSaturateWithoutWrappingAndSilenceIsZero() {
        for (pcm in UsbPcmFormat.entries) {
            val max = ByteArray(pcm.subslotSize) { -1 }.apply {
                this[lastIndex] = 0x7F
                if (pcm == UsbPcmFormat.S24_IN_32_LE) this[0] = 0
            }
            val min = ByteArray(pcm.subslotSize).apply { this[lastIndex] = -128 }
            for (peak in listOf(1.0, 1.25)) {
                assertArrayEquals(max, pack(pcm, peak))
                assertArrayEquals(min, pack(pcm, -peak))
            }
            assertEquals(pcm.scale - 1, unpack(pcm, max).toLong())
            assertEquals(-pcm.scale, unpack(pcm, min).toLong())
            for (invalid in listOf(0.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
                assertArrayEquals(ByteArray(pcm.subslotSize), pack(pcm, invalid))
            }
        }
    }

    @Test fun attenuatedSweepHasNoSignFlipOverflowOrPaddingNoiseAtAnyPrecision() {
        val frames = 48_000
        val ramp = frames / 50 // 20 ms
        val gain = 10.0.pow(-35.0 / 20.0)
        for (pcm in UsbPcmFormat.entries) {
            var phase = 0.0
            var peak = 0L
            repeat(frames) { i ->
                val fade = minOf(i, frames - 1 - i, ramp - 1).toDouble() / (ramp - 1)
                val sample = gain * sin(phase) * fade
                val bytes = pack(pcm, sample)
                if (pcm == UsbPcmFormat.S24_IN_32_LE) assertEquals(0, bytes.first().toInt())
                val code = unpack(pcm, bytes).toLong()
                assertEquals(sample, code.toDouble() / pcm.scale, 0.5 / pcm.scale)
                if (i == 0 || i == frames - 1) assertEquals(0L, code)
                peak = maxOf(peak, abs(code))
                phase += 2 * PI * (100.0 + 1900.0 * i / (frames - 1)) / frames
            }
            assertTrue(peak in (0.999 * gain * pcm.scale).roundToLong()..(gain * pcm.scale).roundToLong())
        }
    }
}
