package com.sonora.core.audio

import android.media.AudioFormat.*
import com.sonora.audio.*

internal data class StreamPlan(
    val tier: Int, val backend: OutputBackend, val rate: Int, val encoding: Int, val perfect: Boolean = false,
    /** A concrete usbfs transport, never an ordinary Android AudioTrack plan. */
    val usbTarget: com.sonora.core.audio.usb.UsbPlaybackTarget? = null,
)

internal object StreamNegotiator {
    fun plans(source: SourceStreamInfo, profile: HardwareProfile, backend: OutputBackend, api: Int, lock: Boolean = true): List<StreamPlan> {
        val result = buildList {
        val bits = source.bitsPerSample ?: 32
        require(source.sampleRate > 0 && bits in 4..32 && source.channels in 1..2) { "Invalid FLAC output format" }
        val mask = if (source.channels == 1) CHANNEL_OUT_MONO else CHANNEL_OUT_STEREO
        val formats = buildList {
            if (bits <= 16) add(ENCODING_PCM_16BIT)
            if (api >= 31) {
                if (bits <= 24) add(ENCODING_PCM_24BIT_PACKED)
                add(ENCODING_PCM_32BIT)
            }
            if (!lock) {
                add(ENCODING_PCM_FLOAT)
                if (bits > 16) add(ENCODING_PCM_16BIT)
            }
            // Android < 12 has no PCM24/PCM32 encodings: a 24-bit source with
            // the lock on would otherwise produce no plans at all and fail
            // on every older phone. Float carries 24-bit values exactly.
            if (size == 0) add(ENCODING_PCM_FLOAT)
        }
        val usb = profile.connected && profile.deviceClass == HardwareDeviceClass.USB_DAC
        val backends = when {
            backend != OutputBackend.Auto -> listOf(backend)
            usb || profile.deviceClass == HardwareDeviceClass.WIRELESS_OR_DIGITAL -> listOf(OutputBackend.DirectPcm, OutputBackend.AAudio)
            else -> listOf(OutputBackend.AAudio, OutputBackend.DirectPcm)
        }
        val mixer = if (api >= 34 && usb && OutputBackend.DirectPcm in backends) profile.bitPerfectModes else emptyList()
        fun attempt(rate: Int, fallback: Int? = null) {
            // Hard invariant: a converted-rate plan must never be constructible,
            // even as a last resort when every source-rate plan fails.
            require(rate == source.sampleRate) {
                "Converted-rate plans are forbidden: $rate Hz != source ${source.sampleRate} Hz"
            }
            if (lock && mixer.isNotEmpty()) for (encoding in formats) {
                if (MixerMode(rate, encoding, mask) in mixer) {
                    add(StreamPlan(fallback ?: 1, OutputBackend.DirectPcm, rate, encoding, true))
                }
            }
            for (encoding in formats) {
                val tier = fallback ?: if (encoding == ENCODING_PCM_FLOAT) 3 else 2
                for (output in backends) {
                    val candidate = StreamPlan(tier, output, rate, encoding)
                    if (fallback != null || candidate !in this) add(candidate)
                }
            }
        }

        // Media policy can advertise a lossless wired format in a wider integer container.
        val wired = profile.deviceClass == HardwareDeviceClass.WIRED_ANALOG ||
            profile.deviceClass == HardwareDeviceClass.HI_RES_WIRED_OR_DAP
        if (api >= 33 && wired && profile.connected && profile.mediaPolicyMatch &&
            backend == OutputBackend.Auto && lock) {
            for (encoding in formats) {
                if (MixerMode(source.sampleRate, encoding, mask) in profile.directModes) {
                    add(StreamPlan(2, OutputBackend.DirectPcm, source.sampleRate, encoding))
                }
            }
        }
        // Source rate only, always: no upsampling and no downsampling, whether
        // or not Pure FLAC lock is on. If the device cannot open the source
        // rate, negotiation fails instead of converting the sample rate.
        attempt(source.sampleRate)
        }
        require(result.isNotEmpty()) { "No source-rate output plan for ${source.sampleRate} Hz" }
        require(result.all { it.rate == source.sampleRate }) {
            "Output plans must stay at the source rate: ${result.map { it.rate }.distinct()} != ${source.sampleRate}"
        }
        return result
    }
}
