package com.sonora.data

import org.junit.Assert.*
import org.junit.Test

class YtmSearchAtvFilterTest {
    @Test fun missWithoutUnambiguousAudio() {
        assertNull(listOf(YtmMetadata("a", "OMV"), YtmMetadata("b", "ATV", "MUSIC_VIDEO_TYPE_OMV"),
            YtmMetadata("c", null), YtmMetadata("d", "UNKNOWN"), YtmMetadata(" ", "ATV")).firstAtv())
    }

    @Test fun acceptsEitherFieldInOrder() {
        val audio = YtmMetadata("a", null, "MUSIC_VIDEO_TYPE_ATV")
        val next = YtmMetadata("b", "ATV")
        assertEquals(audio, listOf(YtmMetadata("c", "OMV"), audio, next).firstAtv())
        assertEquals(next, listOf(next).firstAtv())
    }
}
