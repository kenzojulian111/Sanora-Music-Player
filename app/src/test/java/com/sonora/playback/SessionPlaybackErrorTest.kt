package com.sonora.playback

import androidx.media3.common.PlaybackException
import org.junit.Assert.*
import org.junit.Test

class SessionPlaybackErrorTest {
    @Test fun usbSessionToControllerRetainsTimeoutAndRetryOrReconnectInstruction() {
        for (message in listOf(
            "USB timeout (errno=110) · Press Play to retry",
            "USB timeout (errno=110) · Reconnect DAC",
            "USB transport error (errno=71) · Press Play to retry",
            "USB disconnected (errno=19) · Reconnect DAC",
            "USB open failed · Reconnect DAC",
            "USB setup failed · Press Play to retry",
            "USB cleanup failed · Press Play to retry",
            "USB transport failed · reconnect the DAC to retry",
            "Grant USB permission in Audio Pipeline → Raw",
            "No Direct USB format for 44100 Hz · DAC 48000 Hz",
            "Track 44100 Hz · DAC supports 48000 Hz · SRC OFF",
            "Track 96000 Hz · DAC supports 44100, 48000 Hz · SRC OFF",
        )) {
            val session = sessionPlaybackError(message)
            assertNotEquals(PlaybackException.ERROR_CODE_UNSPECIFIED, session.code)
            if (message.startsWith("USB timeout")) assertEquals(PlaybackException.ERROR_CODE_TIMEOUT, session.code)
            assertEquals(message, playbackErrorText(session.code, session.message, "unused"))
        }
    }

    @Test fun onlyDisplaySafeMessagesCanCrossTheUsbBoundary() {
        val raw = "USB timeout (errno=110) · Press Play to retry\njava.lang.IllegalStateException: private"
        val session = sessionPlaybackError(raw)
        assertFalse(session.message.contains("private"))
        val ui = playbackErrorText(session.code, raw, "unused")
        assertFalse(ui.contains("private"))
        assertTrue(ui.contains("Audio Pipeline"))
        val other = sessionPlaybackError("decoder failure with a private path")
        assertEquals(PlaybackException.ERROR_CODE_UNSPECIFIED, other.code)
        assertEquals("Unable to play this file: decoder. Select another track or retry.",
            playbackErrorText(other.code, other.message, "decoder"))
    }
}
