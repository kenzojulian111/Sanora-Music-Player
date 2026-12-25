package com.sonora.core.audio.usb

/** Integer PCM on the USB wire. UAC places valid bits at the high end of each little-endian subslot. */
enum class UsbPcmFormat(val subslotSize: Int, val bitResolution: Int) {
    S16LE(2, 16),
    S24_3LE(3, 24),
    S24_IN_32_LE(4, 24),
    S32LE(4, 32);

    /** Low-order zero bits. For 24-in-32 the first byte sent is always 0x00. */
    val paddingBits: Int get() = subslotSize * 8 - bitResolution

    companion object {
        /** The caller verifies that the stream advertises integer PCM. Never guess from slot size alone. */
        fun from(format: UsbAudioFormat): UsbPcmFormat? = entries.firstOrNull {
            it.subslotSize == format.subslotSize && it.bitResolution == format.bitResolution
        }
    }
}
