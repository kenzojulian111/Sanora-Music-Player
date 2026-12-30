package com.sonora.core.audio

import android.media.AudioManager
import com.sonora.audio.HardwareDeviceClass
import com.sonora.audio.HardwareProfile
import com.sonora.core.audio.usb.UsbAudioDeviceInfo
import com.sonora.core.audio.usb.UsbAudioRuntime
import com.sonora.core.audio.usb.UsbPcmAudioOutput
import com.sonora.core.audio.usb.selectUsbPlaybackTarget

/** Shared exact-rate transport policy for libFLAC and decoded MediaCodec PCM. */
internal fun pcmOutputPlans(
    source: SourceStreamInfo, profile: HardwareProfile, backend: OutputBackend, api: Int,
    locked: Boolean, mixerFree: Boolean, devices: List<UsbAudioDeviceInfo>,
): List<StreamPlan> {
    val bits = source.bitsPerSample ?: 32
    val target = selectUsbPlaybackTarget(devices, source.sampleRate, source.channels, bits)
    if (mixerFree && (profile.deviceClass == HardwareDeviceClass.USB_DAC || backend != OutputBackend.AAudio) &&
        devices.any { it.hasPermission && it.playbackCapable } && target == null) {
        throw OutputRejected(OpenFailure.RATE_UNSUPPORTED,
            "USB DAC cannot carry the original ${source.sampleRate} Hz / $bits valid bits / ${source.channels} channels. " +
                "No Android mixer is enabled; rate or precision conversion is not allowed.")
    }
    val platform = StreamNegotiator.plans(source, profile, backend, api, locked)
    return if (target != null && backend != OutputBackend.AAudio) {
        listOf(StreamPlan(0, OutputBackend.DirectPcm, source.sampleRate, target.encoding, usbTarget = target)) + platform
    } else platform
}

/** The plan carries the exact USB candidate that passed policy and precision validation. */
internal fun createPcmOutput(
    plan: StreamPlan, audio: AudioManager, gain: Double, dither: Boolean, finished: (String) -> Unit,
): PcmOutput {
    val target = plan.usbTarget ?: return DirectPcmAudioOutput(audio, finished)
    val manager = UsbAudioRuntime.manager
        ?: throw OutputRejected(OpenFailure.DEVICE_DISCONNECTED, "USB discovery service stopped")
    return UsbPcmAudioOutput(manager, target, gain, dither)
}

/** An Android stream is not proof that an attached DAC accepted the original PCM. */
internal fun platformUsbFallbackReason(
    source: SourceStreamInfo, selected: StreamPlan, devices: List<UsbAudioDeviceInfo>,
): String? = if (selected.usbTarget == null && devices.any { it.hasPermission && it.playbackCapable }) {
    "Android platform output is active instead of USB direct for ${source.sampleRate} Hz / ${source.bitsPerSample ?: 32} source bits; " +
        "hardware rate and bit-perfect output are unverified"
} else null
