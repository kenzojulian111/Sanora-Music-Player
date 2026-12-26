package com.sonora.ui.replay

import com.sonora.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ReplayWrapLogoTest {
    @Test fun shortNameStaysOneLine() {
        assertEquals(listOf("Aiobahn +81, DEMONDICE"), wrapTwoLines("Aiobahn +81, DEMONDICE") { it.length <= 30 })
    }

    @Test fun longMultiArtistNameWrapsWithoutTruncation() {
        val lines = wrapTwoLines("Aiobahn +81, DEMONDICE") { it.length <= 12 }
        assertEquals(listOf("Aiobahn +81,", "DEMONDICE"), lines)
        assertEquals("Aiobahn +81, DEMONDICE", lines.joinToString(" "))
    }

    @Test fun singleLongWordIsLeftIntact() {
        assertEquals(listOf("Supercalifragilistic"), wrapTwoLines("Supercalifragilistic") { it.length <= 4 })
    }

    @Test fun logoResolverPointsAtRealAppIcon() {
        assertEquals(R.drawable.sonora_mark, REPLAY_LOGO_RES)
        assertNotEquals(R.drawable.ic_brand_youtube_music, REPLAY_LOGO_RES)
    }
}
