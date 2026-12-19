package com.sonora.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SonoraTokensTest {
    @Test fun accentIsSpecChampagneGold() {
        assertEquals(Color(0xFFE3C57E), SonoraTokens.Accent)
        assertEquals(Color(0xFFF5F5F7), SonoraWhite)
        assertEquals(SonoraTokens.Accent, SonoraAccent)
    }

    @Test fun concentricCornerAddsPadding() {
        assertEquals(18.dp, SonoraTokens.concentricCorner(10.dp, 8.dp))
        assertEquals(24.dp, SonoraTokens.concentricCorner(12.dp, 12.dp))
    }

    @Test fun bloomClampFallsBackForExtremeSeeds() {
        assertEquals(SonoraTokens.Canvas, SonoraTokens.clampBloomColor(Color.White))
        assertEquals(SonoraTokens.Canvas, SonoraTokens.clampBloomColor(Color.Black))
    }

    @Test fun bloomClampCapsChromaAndLightness() {
        val clamped = SonoraTokens.clampBloomColor(Color(0xFF00FF00))
        val (l, c, _) = SonoraTokens.srgbToOklch(clamped)
        // Gamut clipping of the clamped color can shift L a few thousandths.
        assertTrue("L=$l", l in 0.13f..0.23f)
        assertTrue("C=$c", c <= 0.10f)
        val brown = SonoraTokens.clampBloomColor(Color(0xFF8A6D3B))
        val (l2, c2, _) = SonoraTokens.srgbToOklch(brown)
        assertTrue("L=$l2", l2 in 0.13f..0.23f)
        assertTrue("C=$c2", c2 <= 0.10f)
    }

    @Test fun oklchRoundTripIsStable() {
        val seed = Color(0xFF8A6D3B)
        val (l, c, h) = SonoraTokens.srgbToOklch(seed)
        val back = SonoraTokens.oklchToSrgb(l, c, h)
        assertTrue(abs(back.red - seed.red) < 0.02f)
        assertTrue(abs(back.green - seed.green) < 0.02f)
        assertTrue(abs(back.blue - seed.blue) < 0.02f)
    }
}
