package com.sonora.core.audio.usb

/** Binary descriptors include revision and topology. No serial strings, Android device IDs,
 * names or ports are retained. Never use a VID:PID-only wildcard. */
internal data class UsbInterfaceIdentity(
    val vendor: Int, val product: Int, val revision: Int, val uac: Int, val speed: UsbSpeed,
    val number: Int, val alternate: Int, val endpoint: Int, val descriptorSha256: String,
) {
    companion object {
        fun from(info: UsbAudioDeviceInfo, stream: UsbAudioStream): UsbInterfaceIdentity? {
            val read = info.read as? UsbDescriptorRead.Ready ?: return null
            val bytes = read.bytes
            val control = info.descriptors.control ?: return null
            if (!info.hasPermission || info.speed == UsbSpeed.UNKNOWN || bytes.size < 18 ||
                bytes[0].toInt() != 18 || bytes[1].toInt() != 1 || stream !in info.descriptors.playbackStreams) return null
            fun word(offset: Int) = (bytes[offset].toInt() and 255) or ((bytes[offset+1].toInt() and 255) shl 8)
            if (word(8) != info.vendorId || word(10) != info.productId) return null
            return UsbInterfaceIdentity(info.vendorId, info.productId, word(12), control.version, info.speed,
                stream.interfaceNumber, stream.altSetting, stream.endpointAddress, read.fingerprint)
        }
    }
}

internal enum class UsbFeedbackEncoding(val bytes: Int) { Q10_14(3), Q16_16(4) }

/** A rule may narrow a reported IN capacity to a proven transfer width. It cannot
 * invent an endpoint, change bus speed or authorize an unadvertised rate. */
internal data class UsbQuirk(
    val evidence: String, val preferAlternate: Boolean = false, val disableFeatureUnit: Boolean = false,
    val settleMs: Long = 0, val feedback: UsbFeedbackEncoding? = null,
) {
    init { require(evidence.isNotBlank() && settleMs in 0L..100L) }
    fun target(original: UsbProbeTarget) = if (disableFeatureUnit) original.copy(feature = null) else original
}

internal class UsbQuirkTable(private val rules: Map<UsbInterfaceIdentity, UsbQuirk>) {
    fun lookup(info: UsbAudioDeviceInfo, stream: UsbAudioStream): UsbQuirk? {
        if (rules.isEmpty()) return null
        val key = UsbInterfaceIdentity.from(info, stream) ?: return null
        return rules[key]
    }

    companion object {
        // Add a regression fixture and an evidence reference before activating any rule.
        val production = UsbQuirkTable(emptyMap())
    }
}
