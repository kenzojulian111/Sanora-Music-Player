@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.sonora.core.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class SonoraDspAudioProcessorTest {
    private val tap = SonoraDspAudioProcessor()

    @Test fun pcm16() = verify(C.ENCODING_PCM_16BIT)
    @Test fun pcm24Packed() = verify(android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED)
    @Test fun pcm32Integer() = verify(C.ENCODING_PCM_32BIT)
    @Test fun floatPcm() = verify(C.ENCODING_PCM_FLOAT)

    private fun verify(encoding: Int) {
        val format = AudioFormat(48000, 3, encoding)
        assertEquals(format, tap.configure(format))
        tap.flush()
        val bytes = ByteArray(30000 * format.bytesPerFrame) { (it * 31).toByte() }
        val input = ByteBuffer.allocateDirect(bytes.size).put(bytes).apply { flip() }
        val result = ByteBuffer.allocate(bytes.size)
        var previous: ByteBuffer? = null
        while (input.hasRemaining()) {
            tap.queueInput(input)
            val buffer = tap.output
            assertTrue(buffer.hasRemaining())
            if (previous != null) assertSame(previous, buffer)
            previous = buffer
            result.put(buffer)
        }
        assertArrayEquals(bytes, result.array())
        assertTrue(tap.diagnostics().contains("30000 frames"))
        tap.queueEndOfStream()
        assertTrue(tap.isEnded)
        tap.flush()
        assertEquals("No PCM observed", tap.diagnostics())
        tap.reset()
        assertFalse(tap.isActive)
    }

    @Test fun pcm24PackedGainScalesSignedSamples() {
        val processor = SonoraDspAudioProcessor()
        val format = AudioFormat(48000, 1, android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED)
        assertEquals(format, processor.configure(format))
        processor.flush()
        processor.setProcessing(Equalizer(), 0.5)
        val input = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        listOf(0x400000, -0x400000, 0x7fffff, -0x800000).forEach { put24(input, it) }
        input.flip()
        processor.queueInput(input)
        val output = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        val actual = List(4) { get24(output) }
        assertEquals(listOf(0x200000, -0x200000, 0x400000, -0x400000), actual)
    }

    @Test fun pcm32IntegerGainScalesSignedSamples() {
        val processor = SonoraDspAudioProcessor()
        val format = AudioFormat(48000, 1, C.ENCODING_PCM_32BIT)
        assertEquals(format, processor.configure(format))
        processor.flush()
        processor.setProcessing(Equalizer(), 0.5)
        val input = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x40000000).putInt(-0x40000000).putInt(Int.MAX_VALUE).putInt(Int.MIN_VALUE)
        input.flip()
        processor.queueInput(input)
        val output = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x20000000, output.int)
        assertEquals(-0x20000000, output.int)
        assertEquals(0x40000000, output.int)
        assertEquals(-0x40000000, output.int)
    }

    private fun put24(buffer: ByteBuffer, sample: Int) {
        buffer.put(sample.toByte()).put((sample shr 8).toByte()).put((sample shr 16).toByte())
    }

    private fun get24(buffer: ByteBuffer): Int {
        val value = (buffer.get().toInt() and 0xff) or
            ((buffer.get().toInt() and 0xff) shl 8) or
            ((buffer.get().toInt() and 0xff) shl 16)
        return if (value and 0x800000 != 0) value or -0x1000000 else value
    }

    @Test fun registeredGainScalesSamples() {
        val format = AudioFormat(48000, 1, C.ENCODING_PCM_16BIT)
        tap.configure(format)
        tap.flush()
        tap.setProcessing(Equalizer(), 0.5)
        val input = ByteBuffer.allocate(1000 * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(1000) { input.putShort(16384) }
        input.flip()
        tap.queueInput(input)
        val out = tap.output.order(ByteOrder.LITTLE_ENDIAN)
        var max = 0
        while (out.hasRemaining()) max = maxOf(max, abs(out.short.toInt()))
        assertTrue(max in 8190..8194)
        assertEquals(0.5, tap.appliedGain, 1e-9)
    }

    @Test fun registeredEqCutsItsBand() {
        val format = AudioFormat(48000, 1, C.ENCODING_PCM_16BIT)
        val proc = SonoraDspAudioProcessor()
        proc.configure(format)
        proc.flush()
        // -12 dB PK at 1 kHz with -12 dB preamp: band gain x0.251 times the
        // -12 dB headroom trim (x0.251) leaves a 1 kHz tone at ~1/16 amplitude.
        val eq = Equalizer(listOf(Filter(Shape.PK, 1000.0, -12.0, 1.4)), preamp = -12.0)
        proc.setProcessing(eq, 1.0)
        val frames = 4800
        val input = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            input.putShort((16384 * sin(2 * PI * 1000.0 * i / 48000)).toInt().toShort())
        }
        input.flip()
        proc.queueInput(input)
        val out = proc.output.order(ByteOrder.LITTLE_ENDIAN)
        val samples = ShortArray(frames)
        var n = 0
        while (out.hasRemaining()) samples[n++] = out.short
        val tailMax = samples.takeLast(480).maxOf { abs(it.toInt()) }
        assertEquals(frames, n)
        assertTrue("tailMax=$tailMax", tailMax in 900..1200)
        assertEquals(1, proc.appliedFilters)
    }
}
