package com.sonora.ui.nowplaying

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CassetteMechanicsTest {
    @Test fun actualTapePackRadiiConserveAreaAndShowTransferAtSixtyPercent() {
        val empty = HUB_FRACTION * HUB_FRACTION
        for (p in listOf(0f, .5f, .6f, 1f)) {
            val left = cassettePack(p, true)
            val right = cassettePack(p, false)
            assertEquals(1f - empty, left * left + right * right - 2f * empty, 1e-6f)
            assertEquals(p, (right * right - empty) / (1f - empty), 1e-6f)
            if (p == .5f) assertEquals(left, right, 1e-6f)
            if (p == .6f) {
                assertTrue(right > left)
                // At a 40 dp full radius, thickness differs by more than four dp.
                assertTrue((right - left) * 40f > 4f)
            }
        }
        assertEquals(1f, cassettePack(-.2f, true), 1e-6f)
        assertEquals(HUB_FRACTION, cassettePack(1.2f, true), 1e-6f)
    }

    @Test fun ribbonTouchesBothRimsWithoutCrossingEitherAxle() {
        // Spool at the origin; a guide lower and to its left.
        val dx = -146f
        val dy = 135f
        val roller = 13f
        for (p in listOf(0f, .5f, .6f, 1f)) {
            val pack = 40f * cassettePack(p, true)
            val angle = cassetteTangent(dx, dy, pack, roller)
            assertTrue(angle > PI && angle < 1.5 * PI)
            val nx = cos(angle)
            val ny = sin(angle)
            val tapeX = dx + roller * nx - pack * nx
            val tapeY = dy + roller * ny - pack * ny
            // A tangent's direction is perpendicular to both radii at contact.
            assertEquals(0f, nx * tapeX + ny * tapeY, 1e-4f)
        }
    }
}
