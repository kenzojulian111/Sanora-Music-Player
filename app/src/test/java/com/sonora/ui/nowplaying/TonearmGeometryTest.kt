package com.sonora.ui.nowplaying

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TonearmGeometryTest {
    private val decks = listOf(
        TonearmGeometry(300f, 244f, false), TonearmGeometry(300f, 366f, false),
        TonearmGeometry(320f, 284f, false), TonearmGeometry(360f, 428f, false),
        TonearmGeometry(412f, 500f, false), TonearmGeometry(600f, 550f, false),
        TonearmGeometry(420f, 340f, true), TonearmGeometry(220f, 400f, true),
    )

    @Test fun cueingPlacesStylusOutsideRimThenTracksFromOuterToInnerGroove() {
        for (deck in decks) with(deck) {
            val parked = angle(0f, 0f)
            val outer = angle(1f, 0f)
            val inner = angle(1f, 1f)
            assertTrue(parked < outer && outer < inner)
            assertEquals(parked, angle(0f, .7f), 0f)
            assertEquals(outer, angle(1f, -.1f), 0f)
            assertEquals(inner, angle(1f, 1.1f), 0f)
            fun radiusAt(degrees: Float): Float {
                val a = Math.toRadians(degrees.toDouble()).toFloat()
                return hypot(pivotX - length * sin(a) - discX, pivotY + length * cos(a) - discY)
            }
            assertTrue(radiusAt(parked) > radius)
            assertEquals(.95f, radiusAt(outer) / radius, .001f)
            assertEquals(.565f, radiusAt(inner) / radius, .001f)
        }
    }

    @Test fun completeArmSweepClearsRailBadgeAndScreenEdges() {
        for (deck in decks) with(deck) {
            // Portrait rail starts 168dp from the bottom. Include the 32dp badge slot
            // and assume zero status inset (the earliest possible badge position).
            val railX = if (wide) width else width - 14f - 42f
            val badgeY = height - 168f - 32f
            for (step in 0..100) {
                val a = Math.toRadians(angle(step / 100f, 1f).toDouble()).toFloat()
                val x = pivotX - length * sin(a)
                val y = pivotY + length * cos(a)
                // 13-degree bend, collar length, headshell half-width and shadow.
                val headRight = x + unit * (.138f * sin(a + .227f) + .024f + .012f)
                assertTrue(x > unit * .06f && y < height && headRight < railX)
                assertTrue(pivotX + unit * .072f < railX) // shaft and gimbal
                // Bound every rotated corner of the counterweight and stub.
                val weightX = pivotX + unit * (.134f * sin(a) + .071f * cos(a) + .012f)
                val weightY = pivotY + unit * (.071f * sin(a) + .016f)
                assertTrue(pivotY > .152f * unit && weightX < width)
                assertTrue(weightX < railX || weightY < badgeY)
            }
        }
    }
}
