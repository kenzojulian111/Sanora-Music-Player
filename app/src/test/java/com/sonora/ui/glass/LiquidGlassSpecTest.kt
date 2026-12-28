package com.sonora.ui.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntSize
import com.sonora.ui.components.GlassTier
import com.sonora.ui.components.glassCropSize
import com.sonora.ui.theme.SonoraTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassSpecTest {
    @Test fun onlyAnActiveRootWithALayerCanSampleTheBackdrop() {
        for (api in 26..36) {
            val expected = when {
                api < 31 -> GlassTier.Frost
                api < 33 -> GlassTier.Blur
                else -> GlassTier.Lens
            }
            assertEquals(expected, glassBackend(api, false, true, true, null))
            assertEquals(GlassTier.Frost, glassBackend(api, false, false, true, null))
            assertEquals(GlassTier.Frost, glassBackend(api, true, true, true, null))
            assertEquals(GlassTier.Frost, glassBackend(api, false, true, false, null))
            for (parent in LiquidGlassTier.entries) {
                assertEquals(GlassTier.Frost, glassBackend(api, false, true, true, parent))
            }
        }
    }

    @Test fun panelsHaveMoreBlurAndLessDispersionThanSmallLenses() {
        val roles = listOf(LiquidGlassTier.LENS, LiquidGlassTier.CHROME, LiquidGlassTier.SURFACE).map { it.spec }
        assertEquals(listOf(14, 22, 28), roles.map { it.blurRadiusDp })
        assertEquals(listOf(11, 9, 7), roles.map { it.bevelWidthDp })
        for ((a, b) in roles.zipWithNext()) {
            assertTrue(a.refractionStrengthPx > b.refractionStrengthPx)
            assertTrue(a.chromaticDispersionPx > b.chromaticDispersionPx)
            assertTrue(a.specularStrength > b.specularStrength)
            assertTrue(a.iridescentRimAlpha > b.iridescentRimAlpha)
        }
        // LENS small controls stay nearly clear so artwork shows through;
        // CHROME/SURFACE panels keep the stronger obsidian scrim for text.
        for ((spec, range) in roles.zip(listOf(.08f..0.20f, .38f..0.52f, .48f..0.62f))) {
            assertTrue(spec.saturation in 1.28f..1.40f)
            assertTrue(spec.obsidianTintTop in range && spec.obsidianTintBottom in range)
            assertTrue(spec.obsidianTintBottom > spec.obsidianTintTop)
        }
    }

    @Test fun radiusUsesTheShortestSideOfTheRoundedOutCrop() {
        val crop = glassCropSize(IntSize(301, 65))
        assertEquals(16.5f, clampedRadius(200f, crop.width, crop.height), 0f)
        assertEquals(16.5f, clampedRadius(200f, crop.height, crop.width), 0f)
        assertEquals(6.25f, clampedRadius(6.25f, crop.width, crop.height), 0f)
        assertEquals(0f, clampedRadius(4f, 0, 24), 0f)
        for (radius in listOf(-1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, clampedRadius(radius, 24, 24), 0f)
        }
    }

    @Test fun bevelEndsBeforeTheCenterWithNoRefractionOrDispersion() {
        for (role in LiquidGlassTier.entries) {
            val spec = role.spec
            val bevel = spec.bevelWidthDp * 2f
            assertEquals(1f, glassEdgeWeight(0f, bevel), 0f)
            assertEquals(.5f, glassEdgeWeight(bevel / 2f, bevel), 0f)
            for (distance in listOf(bevel, 36f, 300f)) {
                val weight = glassEdgeWeight(distance, bevel)
                assertEquals(0f, spec.refractionStrengthPx * weight, 0f)
                assertEquals(0f, spec.chromaticDispersionPx * weight, 0f)
            }
        }
        assertEquals(0f, glassEdgeWeight(0f, 0f), 0f)
    }

    @Test fun primaryLabelsAndPanelSubtitlesSurviveBrightSaturatedArtwork() {
        for (role in LiquidGlassTier.entries) {
            val spec = role.spec
            val labels = if (role == LiquidGlassTier.SURFACE) {
                listOf(Color.White.copy(.92f), Color.White.copy(.65f), SonoraTokens.Accent)
            } else listOf(Color.White.copy(.92f))
            for (art in listOf(Color.White, Color.Yellow, Color.Cyan, Color.Green, Color.Blue, Color.Red)) {
                val luma = .213f * art.red + .715f * art.green + .072f * art.blue
                fun filtered(v: Float) = ((v - luma) * spec.saturation + luma * (1f - spec.luminanceCompression)).coerceIn(0f, 1f)
                val sample = Color(filtered(art.red), filtered(art.green), filtered(art.blue))
                val tint = spec.tint.copy(spec.obsidianTintTop).compositeOver(sample)
                for (position in listOf(0f, .5f, 1f)) {
                    val sheen = Color.White.copy(spec.sheenAlpha * position).compositeOver(tint)
                    val shade = spec.labelShade + (spec.sheenAlpha + .01f) * position
                    val surface = Color.Black.copy(shade).compositeOver(sheen)
                    // LENS carries only large glyphs (non-text): 3:1 floor.
                    // Panels carry small text and keep the 4.5:1 floor.
                    val floor = if (role == LiquidGlassTier.LENS) 3.0f else 4.5f
                    for (text in labels) {
                        val ratio = (text.compositeOver(surface).luminance() + .05f) / (surface.luminance() + .05f)
                        assertTrue("$role on $art, contrast $ratio", ratio >= floor)
                    }
                }
            }
        }
    }
}
