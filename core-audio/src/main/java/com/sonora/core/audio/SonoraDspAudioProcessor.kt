@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.sonora.core.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

internal class SonoraDspAudioProcessor : BaseAudioProcessor() {
    // Renderer owns the PCM history. Publish only counters to the main thread.
    private val history = ByteArray(65536)
    @Volatile private var total = 0L
    @Volatile private var activeFormat = AudioFormat.NOT_SET

    override fun onConfigure(input: AudioFormat): AudioFormat {
        if (input.encoding != C.ENCODING_PCM_16BIT && input.encoding != C.ENCODING_PCM_FLOAT ||
            input.sampleRate <= 0 || input.channelCount !in 1..32) throw UnhandledAudioFormatException(input)
        return input
    }

    override fun onFlush() {
        // Configure can run while the previous output is still draining.
        replaceOutputBuffer(history.size).flip()
        total = 0
        activeFormat = inputAudioFormat
    }

    override fun onReset() {
        history.fill(0)
        activeFormat = AudioFormat.NOT_SET
        total = 0
    }

    override fun queueInput(input: ByteBuffer) {
        if (!input.hasRemaining()) return
        val frame = inputAudioFormat.bytesPerFrame
        val count = minOf(input.remaining(), history.size / frame * frame)
        require(count % frame == 0)
        val output = replaceOutputBuffer(count)
        val start = input.position()
        val written = total
        val offset = (written % history.size).toInt()
        val first = minOf(count, history.size - offset)
        input.get(history, offset, first)
        if (first < count) input.get(history, 0, count - first)
        val end = input.position()
        val limit = input.limit()
        input.position(start)
        input.limit(end)
        output.put(input).flip()
        input.limit(limit)
        total = written + count
    }

    fun diagnostics(): String {
        val format = activeFormat
        val bytes = total
        if (bytes == 0L || format.bytesPerFrame <= 0) return "No PCM observed"
        val encoding = if (format.encoding == C.ENCODING_PCM_FLOAT) "float" else "16-bit"
        return "PCM $encoding ${format.sampleRate} Hz ${format.channelCount} ch, ${bytes / format.bytesPerFrame} frames since flush"
    }
}
