package com.sonora.ui.replay

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectorCardTest {
    @Test fun restingBottomLeftClearsTheOldScrollBoundary() {
        val card = fitCollector(420f, 620f, 290f)
        assertEquals(290f, card.width, .01f)
        val halfHeight = card.width / CollectorMotion.aspect / 2
        val angle = Math.toRadians(CollectorMotion.roll.toDouble())
        val bottomLeft = halfHeight * cos(angle) - card.width / 2 * sin(angle)
        assertTrue(bottomLeft > halfHeight + 9)
        assertTrue(bottomLeft + 24 <= card.stageHeight / 2)
    }

    @Test fun allCornersFitDuringFlipSpringAndDrag() {
        // Usable area after system bars, replay controls and heading, in dp.
        for ((width, height) in listOf(320 to 365, 360 to 486, 393 to 660, 640 to 180, 840 to 1050)) {
            val preferred = minOf(406f, (width - 44) * 290f / 338f, (height + 32) * 290f / 590f)
            val card = fitCollector(width.toFloat(), height.toFloat(), preferred)
            assertTrue(card.width in (preferred * .7f)..preferred)
            assertTrue(card.stageHeight <= height + .001f)
            for (step in 0..104) {
                val f = step / 100f
                for (x in -1..1) for (y in -1..1) {
                    assertFits(card, width, f, x, y)
                }
            }
        }
    }

    // Independently project every corner through the three rotations and perspective divide.
    private fun assertFits(card: CollectorLayout, width: Int, f: Float, x: Int, y: Int) = with(CollectorMotion) {
        val rz = Math.toRadians(roll.toDouble())
        val rx = Math.toRadians((-y * pitch).toDouble())
        val ry = Math.toRadians((x * yaw - flip * (1 - f)).toDouble())
        for (left in listOf(-1, 1)) for (top in listOf(-1, 1)) {
            val u = left * card.width / 2 * scale(f)
            val v = top * card.width / aspect / 2 * scale(f)
            val a = u * cos(rz) - v * sin(rz)
            val b = u * sin(rz) + v * cos(rz)
            val dx = a * cos(ry)
            val dy = b * cos(rx) + a * sin(ry) * sin(rx)
            val depth = b * sin(rx) - a * sin(ry) * cos(rx)
            val perspective = 1 / (1 - abs(depth) / (72 * camera))
            assertTrue(abs(dx) * perspective + card.slideLimit + 24 <= width / 2f)
            assertTrue(abs(dy) * perspective + abs(1 - f) * card.rise + 24 <= card.stageHeight / 2f)
        }
    }
}
