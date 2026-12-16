@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.sonora.core.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Media3-side DSP tap. With no EQ registered and unity gain this is a
 * byte-exact passthrough (the common diagnostic case). When the playback
 * engine registers an [Equalizer] (the same per-route profiles the native
 * FLAC engine uses) and/or a ReplayGain multiplier, frames are filtered
 * with the same RBJ biquads and headroom trim as the native path — so
 * Media3-routed sources (streaming AAC/Opus, forced fallback) sound the
 * same as native FLAC instead of bypassing every control.
 */
internal class SonoraDspAudioProcessor : BaseAudioProcessor() {
    // Renderer owns the PCM history. Publish only counters to the main thread.
    private val history = ByteArray(65536)
    @Volatile private var total = 0L
    @Volatile private var activeFormat = AudioFormat.NOT_SET

    @Volatile private var pendingEq: Equalizer = Equalizer()
    @Volatile private var pendingGain: Double = 1.0
    @Volatile private var pendingVersion: Long = 0
    @Volatile var appliedFilters: Int = 0
        private set
    @Volatile var appliedGain: Double = 1.0
        private set

    // Audio-thread_owned filter state, rebuilt when the registered EQ/gain
    // version or the stream format changes.
    private var appliedVersion: Long = -1
    private var stages: List<Biquad> = emptyList()
    private var trimGain: Double = 1.0
    private var states: Array<DoubleArray> = emptyArray() // per channel: [z1..., z2...] interleaved by stage

    /** Called from the engine (main thread). Safe to call repeatedly; identical input is a no-op. */
    fun setProcessing(eq: Equalizer, gain: Double) {
        val g = if (gain.isFinite() && gain > 0.0) gain else 1.0
        if (eq == pendingEq && g == pendingGain) return
        pendingEq = eq
        pendingGain = g
        pendingVersion++
    }

    override fun onConfigure(input: AudioFormat): AudioFormat {
        if (input.encoding != C.ENCODING_PCM_16BIT && input.encoding != C.ENCODING_PCM_FLOAT ||
            input.sampleRate <= 0 || input.channelCount !in 1..32) throw UnhandledAudioFormatException(input)
        appliedVersion = -1 // rebuild coefficients for this rate/channel layout
        return input
    }

    override fun onFlush() {
        // Configure can run while the previous output is still draining.
        replaceOutputBuffer(history.size).flip()
        total = 0
        activeFormat = inputAudioFormat
        resetStates()
    }

    override fun onReset() {
        history.fill(0)
        activeFormat = AudioFormat.NOT_SET
        total = 0
        appliedVersion = -1
        stages = emptyList()
        trimGain = 1.0
    }

    private fun resetStates() {
        for (s in states) s.fill(0.0)
    }

    private fun ensureCoefficients() {
        if (appliedVersion == pendingVersion) return
        val format = inputAudioFormat
        val eq = pendingEq
        val response = if (eq.filters.isEmpty() || format.sampleRate <= 0) null else eq.prepare(format.sampleRate)
        stages = response?.stages ?: emptyList()
        trimGain = response?.let { Math.pow(10.0, it.trim / 20.0) } ?: 1.0
        states = Array(format.channelCount) { DoubleArray(stages.size * 2) }
        appliedVersion = pendingVersion
        appliedFilters = stages.size
        appliedGain = pendingGain * trimGain
    }

    private fun processSample(x: Double, channel: Int): Double {
        var y = x
        val state = states[channel]
        for (i in stages.indices) {
            val b = stages[i]
            val z1 = state[i]
            val z2 = state[stages.size + i]
            val out = b.b0 * y + z1
            state[i] = b.b1 * y - b.a1 * out + z2
            state[stages.size + i] = b.b2 * y - b.a2 * out
            y = out
        }
        return y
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
        ensureCoefficients()
        val multiplier = pendingGain * trimGain
        if (stages.isEmpty() && multiplier == 1.0) {
            output.put(input).flip()
        } else {
            val channels = inputAudioFormat.channelCount
            val floatPcm = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
            input.order(ByteOrder.LITTLE_ENDIAN)
            output.order(ByteOrder.LITTLE_ENDIAN)
            while (input.hasRemaining()) {
                for (ch in 0 until channels) {
                    val processed = if (floatPcm) {
                        processSample(input.float.toDouble(), ch) * multiplier
                    } else {
                        processSample(input.short / 32768.0, ch) * multiplier
                    }
                    if (floatPcm) output.putFloat(processed.coerceIn(-1.0, 1.0).toFloat())
                    else output.putShort((processed.coerceIn(-1.0, 1.0) * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort())
                }
            }
            output.flip()
        }
        input.limit(limit)
        total = written + count
    }

    fun diagnostics(): String {
        val format = activeFormat
        val bytes = total
        if (bytes == 0L || format.bytesPerFrame <= 0) return "No PCM observed"
        val encoding = if (format.encoding == C.ENCODING_PCM_FLOAT) "float" else "16-bit"
        val dsp = if (appliedFilters > 0 || appliedGain != 1.0) " · EQ ${appliedFilters} filters · gain ${"%.3f".format(appliedGain)}" else ""
        return "PCM $encoding ${format.sampleRate} Hz ${format.channelCount} ch, ${bytes / format.bytesPerFrame} frames since flush$dsp"
    }
}
