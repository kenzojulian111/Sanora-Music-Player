@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.sonora.core.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.*
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class SonoraDspAudioProcessorTest {
    private val tap = SonoraDspAudioProcessor()

    @Test fun pcm16() = verify(C.ENCODING_PCM_16BIT)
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

    @Test(expected = UnhandledAudioFormatException::class)
    fun rejects32BitInteger() { tap.configure(AudioFormat(48000, 2, C.ENCODING_PCM_32BIT)) }
}
