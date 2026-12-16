package com.sonora.audio

import android.media.*
import android.media.AudioDeviceInfo.*
import android.media.AudioFormat.*
import android.os.Build
import android.os.SystemClock
import com.sonora.core.audio.RouteDevice
import com.sonora.core.audio.toRouteDevice

/** USB_DAC denotes an Android USB audio sink. The framework exposes no proof of the physical DAC. */
enum class HardwareDeviceClass { USB_DAC, HI_RES_WIRED_OR_DAP, WIRELESS_OR_DIGITAL, STANDARD_INTERNAL, WIRED_ANALOG, UNKNOWN }
enum class RouteConfidence { UNKNOWN, CANDIDATE, ROUTED }
enum class CapabilitySource { AUDIO_DEVICE_INFO, MEDIA_POLICY, DIRECT_PROFILES, MIXER_ATTRIBUTES, PRIMARY_RATE_PROPERTY }
enum class MixerStatus { NOT_APPLICABLE, API_UNAVAILABLE, EMPTY, UNSUPPORTED, AVAILABLE, PERMISSION_DENIED, FAILED }
data class MixerMode(val rate: Int, val encoding: Int, val mask: Int)

data class HardwareProfile(
    val deviceId: Int, val deviceClass: HardwareDeviceClass, val displayName: String,
    val supportedSampleRates: List<Int>, val supportedEncodings: List<Int>,
    val nativeMixerRateHz: Int? = null, val framesPerBurst: Int = 256,
    val bitPerfectModes: List<MixerMode> = emptyList(), val directModes: List<MixerMode> = emptyList(),
    val deviceType: Int = TYPE_UNKNOWN, val productName: String = "",
    val isSink: Boolean = deviceId > 0, val isSource: Boolean = false,
    val observedAtMs: Long = 0, val mediaPolicyMatch: Boolean = false,
    val confidence: RouteConfidence = if (isSink) RouteConfidence.CANDIDATE else RouteConfidence.UNKNOWN,
    val eqEndpoint:String = "port-$deviceId",
    val mixerModes: List<MixerMode> = emptyList(), val mixerStatus: MixerStatus = MixerStatus.NOT_APPLICABLE,
) {
    val connected get() = isSink && deviceId > 0
    val provenance get() = buildSet {
        if (connected) add(CapabilitySource.AUDIO_DEVICE_INFO)
        if (mediaPolicyMatch) add(CapabilitySource.MEDIA_POLICY)
        if (directModes.isNotEmpty()) add(CapabilitySource.DIRECT_PROFILES)
        if (mixerModes.isNotEmpty() || bitPerfectModes.isNotEmpty()) add(CapabilitySource.MIXER_ATTRIBUTES)
        if (nativeMixerRateHz != null) add(CapabilitySource.PRIMARY_RATE_PROPERTY)
    }
}

object HardwareAudioProfiler {
    fun classify(d: RouteDevice): HardwareDeviceClass {
        if (!d.isSink) return HardwareDeviceClass.UNKNOWN
        return when (d.type) {
            TYPE_USB_DEVICE, TYPE_USB_HEADSET, TYPE_USB_ACCESSORY -> HardwareDeviceClass.USB_DAC
            TYPE_WIRED_HEADPHONES, TYPE_WIRED_HEADSET, TYPE_LINE_ANALOG, TYPE_AUX_LINE, TYPE_DOCK_ANALOG ->
                if (d.sampleRates.any { it > 48000 } || d.encodings.any { it == ENCODING_PCM_24BIT_PACKED || it == ENCODING_PCM_32BIT })
                    HardwareDeviceClass.HI_RES_WIRED_OR_DAP else HardwareDeviceClass.WIRED_ANALOG
            TYPE_BLUETOOTH_A2DP, TYPE_BLUETOOTH_SCO, TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER, TYPE_BLE_BROADCAST,
            TYPE_HEARING_AID, TYPE_HDMI, TYPE_HDMI_ARC, TYPE_HDMI_EARC, TYPE_LINE_DIGITAL, TYPE_IP -> HardwareDeviceClass.WIRELESS_OR_DIGITAL
            TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER_SAFE, TYPE_BUILTIN_EARPIECE -> HardwareDeviceClass.STANDARD_INTERNAL
            else -> HardwareDeviceClass.UNKNOWN
        }
    }

    internal fun productLabel(label: String, raw: String): String {
        val product = raw.filterNot { it.isISOControl() }.trim().take(80)
        return if (product.isBlank() || product.equals(label, true) || product.equals(Build.MODEL, true)) label else "$label · $product"
    }

    fun name(d: RouteDevice): String {
        if (!d.isSink) return "Android input"
        val label = when (d.type) {
            TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER_SAFE -> return "Phone Speaker"
            TYPE_BUILTIN_EARPIECE -> return "Earpiece"
            TYPE_WIRED_HEADPHONES -> return "Wired Headphones"
            TYPE_WIRED_HEADSET -> return "Wired Headset"
            TYPE_LINE_ANALOG, TYPE_AUX_LINE, TYPE_DOCK_ANALOG -> return "Analog output"
            TYPE_USB_DEVICE, TYPE_USB_HEADSET, TYPE_USB_ACCESSORY -> "USB audio"
            TYPE_BLUETOOTH_A2DP, TYPE_BLUETOOTH_SCO, TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER, TYPE_BLE_BROADCAST, TYPE_HEARING_AID -> "Bluetooth"
            TYPE_HDMI, TYPE_HDMI_ARC, TYPE_HDMI_EARC -> "HDMI"
            else -> return d.name.filterNot { it.isISOControl() }.trim().take(80).ifBlank { "Android output" }
        }
        return productLabel(label, d.name)
    }

    fun select(devices: List<RouteDevice>, routed: Int?, mediaId: Int? = null): RouteDevice? {
        if (routed != null) devices.find { it.isSink && it.id == routed }?.let { return it }
        return devices.filter { it.isSink }.minByOrNull {
            if (it.id == mediaId) -1 else when (classify(it)) {
                HardwareDeviceClass.USB_DAC -> 0
                HardwareDeviceClass.HI_RES_WIRED_OR_DAP, HardwareDeviceClass.WIRED_ANALOG -> 1
                HardwareDeviceClass.WIRELESS_OR_DIGITAL -> 2
                HardwareDeviceClass.STANDARD_INTERNAL -> if (it.type == TYPE_BUILTIN_EARPIECE) 4 else 3
                HardwareDeviceClass.UNKNOWN -> 5
            }
        }
    }

    // Keep the framework's modes grouped by endpoint and distinguish an empty probe from a rejected one.
    internal fun discoverMixer(profile: HardwareProfile, query: () -> List<Pair<MixerMode, Boolean>>?): HardwareProfile {
        fun unavailable(status: MixerStatus) = profile.copy(mixerModes = emptyList(), bitPerfectModes = emptyList(), mixerStatus = status)
        if (!profile.connected) return unavailable(MixerStatus.NOT_APPLICABLE)
        return try {
            val modes = query() ?: return unavailable(MixerStatus.API_UNAVAILABLE)
            val perfect = modes.filter { it.second }.map { it.first }.distinct()
            val status = when {
                modes.isEmpty() -> MixerStatus.EMPTY
                perfect.isEmpty() -> MixerStatus.UNSUPPORTED
                else -> MixerStatus.AVAILABLE
            }
            profile.copy(mixerModes = modes.map { it.first }.distinct(), bitPerfectModes = perfect, mixerStatus = status)
        } catch (_: SecurityException) {
            unavailable(MixerStatus.PERMISSION_DENIED)
        } catch (_: RuntimeException) {
            unavailable(MixerStatus.FAILED)
        }
    }

    fun inspect(audio: AudioManager, routed: Int? = null): HardwareProfile {
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val mediaId = if (Build.VERSION.SDK_INT >= 33) runCatching {
            audio.getAudioDevicesForAttributes(attrs).singleOrNull()?.id
        }.getOrNull() else null
        val d = select(outputs.map { it.toRouteDevice() }, routed, mediaId)
        val device = outputs.find { it.id == d?.id && it.isSink }
        val policyMatch = d != null && d.id == mediaId
        // These profiles follow media policy, which may differ from a manually routed stream.
        val directModes = if (Build.VERSION.SDK_INT >= 33 && policyMatch) runCatching {
            audio.getDirectProfilesForAttributes(attrs).orEmpty().asSequence()
                .filter { it.encapsulationType == AudioProfile.AUDIO_ENCAPSULATION_TYPE_NONE }
                .filter { it.format in listOf(ENCODING_PCM_16BIT, ENCODING_PCM_24BIT_PACKED, ENCODING_PCM_32BIT, ENCODING_PCM_FLOAT) }
                .flatMap { format -> format.sampleRates.asSequence().flatMap { rate ->
                    format.channelMasks.asSequence().map { mask -> MixerMode(rate, format.format, mask) }
                } }.distinct().toList()
        }.getOrDefault(emptyList()) else emptyList()
        fun property(key: String) = audio.getProperty(key)?.toIntOrNull()?.takeIf { it > 0 }
        val profile = HardwareProfile(
            deviceId = d?.id ?: routed ?: 0,
            deviceClass = d?.let(::classify) ?: HardwareDeviceClass.UNKNOWN,
            displayName = d?.let(::name) ?: "Android output",
            supportedSampleRates = d?.sampleRates.orEmpty(), supportedEncodings = d?.encodings.orEmpty(),
            nativeMixerRateHz = property(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE),
            framesPerBurst = property(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER) ?: 256,
            directModes = directModes, deviceType = d?.type ?: TYPE_UNKNOWN, productName = d?.name.orEmpty(),
            isSink = d?.isSink == true, isSource = d?.isSource == true,
            observedAtMs = SystemClock.elapsedRealtime(), mediaPolicyMatch = policyMatch,
            eqEndpoint = when {
                d?.type in listOf(TYPE_BUILTIN_SPEAKER,TYPE_BUILTIN_EARPIECE,TYPE_WIRED_HEADPHONES,TYPE_WIRED_HEADSET,TYPE_LINE_ANALOG,TYPE_AUX_LINE) -> "jack"
                Build.VERSION.SDK_INT >= 28 && !device?.address.isNullOrBlank() -> java.util.UUID.nameUUIDFromBytes(device.address.toByteArray()).toString()
                else -> "port-$routed"
            },
            confidence = when {
                d == null -> RouteConfidence.UNKNOWN
                d.id == routed -> RouteConfidence.ROUTED
                else -> RouteConfidence.CANDIDATE
            },
        )
        if (device == null) return profile
        return discoverMixer(profile) {
            if (Build.VERSION.SDK_INT < 34) return@discoverMixer null
            audio.getSupportedMixerAttributes(device).map {
                MixerMode(it.format.sampleRate, it.format.encoding, it.format.channelMask) to
                    (it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT)
            }
        }
    }
}
