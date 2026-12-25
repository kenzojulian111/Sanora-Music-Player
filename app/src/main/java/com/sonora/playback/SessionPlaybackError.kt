@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora.playback

import androidx.media3.common.PlaybackException

// The app and MediaController can reconnect separately. Pass an actionable,
// display-safe message through Media3, never the raw USB log or native trace.
private const val USB_OUTPUT_ERROR = PlaybackException.CUSTOM_ERROR_CODE_BASE + 1
private const val USB_FAILURE = "USB playback failed · Check Audio Pipeline → Raw"
private val transport = Regex(
    """USB (?:(?:timeout|transport error|disconnected) \(errno=\d{1,4}\)|(?:open|cleanup|setup) failed) · (?:Press Play to retry|Reconnect DAC)"""
)
private val format = Regex("""No Direct USB format for \d+ Hz(?: · DAC \d+(?:, \d+)* Hz)?""")
private val rateMismatch = Regex("""Track \d+ Hz · DAC supports \d+(?:, \d+)* Hz · SRC OFF""")
private val usbMessages = setOf(
    "Grant USB permission in Audio Pipeline → Raw",
    "Connect one USB DAC at a time",
    "USB descriptors unavailable · run Probe in Raw",
    "Unsupported Direct USB profile or unknown bus speed",
    "Direct USB requires mono or stereo FLAC",
    "Android output blocked · reopen on Direct USB",
    "This source requires Android audio. Direct USB supports native FLAC only.",
    "USB busy · wait for the current session to close",
    "USB transport failed · reconnect the DAC to retry",
)

internal data class SessionPlaybackError(val message: String, val code: Int)

internal fun sessionPlaybackError(message: String): SessionPlaybackError {
    val safe = when {
        message in usbMessages || (message.length <= 256 && (transport.matches(message) ||
            format.matches(message) || rateMismatch.matches(message))) -> message
        message.startsWith("USB ") || message.startsWith("Direct USB ") -> USB_FAILURE
        else -> return SessionPlaybackError(message, PlaybackException.ERROR_CODE_UNSPECIFIED)
    }
    val code = if (safe.startsWith("USB timeout ")) PlaybackException.ERROR_CODE_TIMEOUT else USB_OUTPUT_ERROR
    return SessionPlaybackError(safe, code)
}

internal fun playbackErrorText(code: Int, message: String?, codeName: String): String {
    if (code == USB_OUTPUT_ERROR || code == PlaybackException.ERROR_CODE_TIMEOUT) {
        val safe = message?.let(::sessionPlaybackError)
        if (safe?.code == code) return safe.message
        if (code == USB_OUTPUT_ERROR) return USB_FAILURE
    }
    return "Unable to play this file: $codeName. Select another track or retry."
}
