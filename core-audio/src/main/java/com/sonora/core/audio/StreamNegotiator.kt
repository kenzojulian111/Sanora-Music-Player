package com.sonora.core.audio

import android.media.AudioFormat.*
import com.sonora.audio.*

internal data class StreamPlan(val tier:Int,val backend:OutputBackend,val rate:Int,val encoding:Int,val perfect:Boolean=false)

internal object StreamNegotiator {
    fun plans(source: SourceStreamInfo, profile: HardwareProfile, backend: OutputBackend, api: Int, lock: Boolean = true): List<StreamPlan> = buildList {
        val bits = source.bitsPerSample ?: 32
        require(source.sampleRate > 0 && bits in 4..32 && source.channels in 1..2) { "Invalid FLAC output format" }
        val mask = if (source.channels == 1) CHANNEL_OUT_MONO else CHANNEL_OUT_STEREO
        val formats = buildList {
            if (bits <= 16) add(ENCODING_PCM_16BIT)
            if (api >= 31) {
                if (bits <= 24) add(ENCODING_PCM_24BIT_PACKED)
                add(ENCODING_PCM_32BIT)
            }
            add(ENCODING_PCM_FLOAT)
            if (bits > 16) add(ENCODING_PCM_16BIT)
        }
        val usb = profile.connected && profile.deviceClass == HardwareDeviceClass.USB_DAC
        val backends = when {
            backend != OutputBackend.Auto -> listOf(backend)
            usb || profile.deviceClass == HardwareDeviceClass.WIRELESS_OR_DIGITAL -> listOf(OutputBackend.DirectPcm, OutputBackend.AAudio)
            else -> listOf(OutputBackend.AAudio, OutputBackend.DirectPcm)
        }
        val mixer = if (api >= 34 && usb && OutputBackend.DirectPcm in backends) profile.bitPerfectModes else emptyList()
        fun attempt(rate: Int, fallback: Int? = null) {
            if (lock && mixer.isNotEmpty()) for (encoding in formats) {
                if (encoding == ENCODING_PCM_FLOAT || (encoding == ENCODING_PCM_16BIT && bits > 16)) continue
                if (MixerMode(rate, encoding, mask) in mixer) {
                    add(StreamPlan(fallback ?: 1, OutputBackend.DirectPcm, rate, encoding, true))
                }
            }
            for (encoding in formats) {
                val tier = fallback ?: if (encoding == ENCODING_PCM_FLOAT) 3 else 2
                for (output in backends) add(StreamPlan(tier, output, rate, encoding))
            }
        }

        // An advertised device list may omit a valid client stream rate.
        attempt(source.sampleRate)
        val advertised = buildSet {
            addAll(profile.supportedSampleRates)
            if (OutputBackend.DirectPcm in backends) {
                val modes = if (api >= 33) profile.directModes else emptyList()
                val usbModes = if (api >= 34 && usb) profile.mixerModes + mixer else emptyList()
                for (mode in modes + usbModes) if (mode.mask == mask && mode.encoding in formats) add(mode.rate)
            }
        }
        advertised.filter { it in 1 until source.sampleRate }.sortedDescending().forEach { attempt(it, 4) }
        profile.nativeMixerRateHz?.takeIf { it in 1 until source.sampleRate && it !in advertised }?.let { attempt(it, 5) }
    }
}
