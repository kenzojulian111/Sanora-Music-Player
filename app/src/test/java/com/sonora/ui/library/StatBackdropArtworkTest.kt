package com.sonora.ui.library

import androidx.compose.ui.graphics.toArgb
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StatBackdropArtworkTest {
    private val hero = Any()
    private val art = Any()

    @Test fun timeListenedAndTopSongUseTopSongArtwork() {
        assertSame(hero, statBackdropArtwork(0, hero, art))
        assertSame(hero, statBackdropArtwork(1, hero, art))
        assertSame(hero, statBackdropArtwork(0, hero, null))
        assertSame(hero, statBackdropArtwork(1, hero, null))
    }

    @Test fun artistAndAlbumPreferOwnArtwork() {
        assertSame(art, statBackdropArtwork(2, hero, art))
        assertSame(art, statBackdropArtwork(3, hero, art))
    }

    @Test fun artistAndAlbumFallBackToTopSongArtwork() {
        assertSame(hero, statBackdropArtwork(2, hero, null))
        assertSame(hero, statBackdropArtwork(3, hero, null))
    }

    @Test fun missingTopSongStillAllowsIndependentArtistAndAlbumCovers() {
        assertNull(statBackdropArtwork(0, null, art))
        assertNull(statBackdropArtwork(1, null, art))
        assertSame(art, statBackdropArtwork(2, null, art))
        assertSame(art, statBackdropArtwork(3, null, art))
    }

    @Test fun allEmptyStaysNull() {
        assertNull(statBackdropArtwork(0, null, null))
        assertNull(statBackdropArtwork(2, null, null))
        assertNull(statBackdropArtwork(3, null, null))
    }

    @Test fun missingArtworkUsesObsidian() {
        assertNull(statBackdropArtwork<Any>(1, null, null))
        assertEquals(0xff141418.toInt(), ObsidianBase.toArgb())
    }

    @Test fun cacheTracksArtworkSourceAndEmbeddedCoverChanges() {
        val track = com.sonora.data.Track("id", "song", "", "", "", 0, null, "cover", modified = 3L)
        assertEquals(StatArtKey("cover", 3L, 6), track.statArtKey())
        assertTrue(track.statArtKey() != track.copy(modified = 4L).statArtKey())
        val embedded = track.copy(artworkUri = null, pictureOffset = 20, pictureLength = 500)
        assertTrue(embedded.statArtKey() != embedded.copy(pictureOffset = 30).statArtKey())
    }

    @Test fun tintSurvivesDarkeningAndHighlightClipping() {
        for (seed in listOf(0xffff2459, 0xff2964ff, 0xffffcede, 0xffcadbff)) {
            val base = tintedBaseColor(seed.toInt())
            val delta = (base shr 16 and 255) - (base and 255)
            if (seed shr 16 and 255 == 255L) assertTrue(delta >= 5) else assertTrue(delta <= -5)
        }
    }

    @Test fun whiteTextHasContrastEvenWithMaximumBloomAndLightestScrim() {
        assertTrue(WASH_ALPHA in 0.52f..0.65f && GLOW_ALPHA in 0.34f..0.46f)
        assertTrue(SCRIM_LIGHT in 0.10f..0.18f && SCRIM_DARK in 0.52f..0.62f)
        for (r in 0..255 step 17) for (g in 0..255 step 17) for (b in 0..255 step 17) {
            val rgb = -0x1000000 or (r shl 16) or (g shl 8) or b
            assertTrue(statLuminance(tintedBaseColor(rgb)) <= .015f)
            assertTrue(statLuminance(washPixel(rgb)) <= .245f)
            assertTrue(statLuminance(vibrantAccent(rgb)) <= .27f)
        }
        // Linear-light blending bounds sRGB blending from above by convexity.
        val wash = .015f * (1 - WASH_ALPHA) + .245f * WASH_ALPHA
        val bloom = wash * (1 - GLOW_ALPHA) + .27f * GLOW_ALPHA
        val brightest = bloom * (1 - SCRIM_LIGHT) + .015f * SCRIM_LIGHT
        assertTrue(1.05f / (brightest + .05f) >= 4.5f)
    }

    @Test fun minutesUseWholeMinutesAndCommaGrouping() {
        assertEquals("338", listeningMinutes(338 * 60_000L + 59_999))
        assertEquals("6,136", listeningMinutes(6136 * 60_000L))
        assertEquals("0", listeningMinutes(0))
    }

    @Test fun membershipDateUsesLocalMonthAndYear() {
        val time = Instant.parse("2026-12-31T18:00:00Z").toEpochMilli()
        assertEquals("12/26", memberSince(time, ZoneOffset.UTC))
        assertEquals("01/27", memberSince(time, ZoneOffset.ofHours(8)))
        assertNull(memberSince(null))
    }
}
