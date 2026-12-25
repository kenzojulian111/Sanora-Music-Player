package com.sonora.ui.nowplaying

import androidx.compose.ui.geometry.Offset
import com.sonora.core.audio.Equalizer
import com.sonora.core.audio.Filter
import com.sonora.core.audio.Shape
import com.sonora.core.audio.frequencies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EqGraphTest {
    private val plot = EqPlot(left = 35f, top = 12f, width = 300f, height = 166f, limit = 12.0)

    @Test fun noNegativeZeroAtDisplayPrecision() {
        assertEquals("0.00", eqGraphNumber(-0.0))
        assertEquals("0.00", eqGraphNumber(-.0049))
        assertEquals("0.0", eqGraphNumber(-.041, 1))
        assertEquals("-0.01", eqGraphNumber(-.0051))
        assertEquals("1.41", eqGraphNumber(1.4142))
    }

    @Test fun equalDecadesAndReversibleLogCoordinates() {
        assertEquals(35f, plot.x(20.0), .0001f)
        assertEquals(135f, plot.x(200.0), .0001f)
        assertEquals(235f, plot.x(2_000.0), .0001f)
        assertEquals(335f, plot.x(20_000.0), .0001f)
        for (hz in listOf(20.0, 30.5, 450.0, 1000.0, 12_345.0, 20_000.0)) {
            assertEquals(hz, plot.hz(plot.x(hz)), hz * .000001)
        }
        assertEquals(12.0, plot.db(plot.top), 1e-6)
        assertEquals(-12.0, plot.db(plot.bottom), 1e-6)
        for (db in listOf(-15.0, -3.25, 0.0, 6.5, 12.0, 15.0)) {
            assertEquals(db, plot.db(plot.y(db)), .00001)
        }
    }

    @Test fun draggingPreservesShapeQAndBypassAndClampsToSafeBounds() {
        val original = Filter(Shape.HSC, hz = 123.0, db = -2.5, q = 2.3, enabled = false)
        assertEquals(original.copy(hz = 20.0, db = 15.0), plot.filterAt(-50f, -40f, original))
        assertEquals(original.copy(hz = 20_000.0, db = -15.0), plot.filterAt(600f, 420f, original))
        assertEquals(original.copy(hz = 4_000.0, db = 4.2), plot.filterAt(plot.x(4_000.0), plot.y(4.2), original))
        assertEquals(12.0, axisLimit(11.99), 0.0)
        assertEquals(18.0, axisLimit(12.01), 0.0)
        assertEquals(30.0, axisLimit(27.0), 0.0)
    }

    @Test fun addRejectsOutsidePlotAndSixteenthBandAndPreservesPreamp() {
        val eq = Equalizer(List(14) { Filter() }, preamp = -3.5)
        assertSame(eq, plot.add(eq, Offset(0f, 0f)))
        val full = plot.add(eq, Offset(plot.x(50.0), plot.y(6.0)))
        assertEquals(15, full.filters.size)
        assertEquals(Filter(hz = 50.0, db = 6.0), full.filters.last())
        assertEquals(-3.5, full.preamp, 0.0)
        assertSame(full, plot.add(full, Offset(80f, 120f)))
        assertEquals(9, plot.nearest(full, Offset(plot.x(1000.0), plot.y(0.0)), 18f, selected = 9))
        assertEquals(-1, plot.nearest(full, Offset(50f, 130f), 18f, selected = 9))
    }

    @Test fun sampledFilterResponseMatchesEngineWithoutIncludingPreamp() {
        val eq = Equalizer(listOf(
            Filter(Shape.PK, 980.0, 4.0, 1.41), Filter(Shape.LSC, 140.0, -3.0, .7),
            Filter(Shape.HSC, 5_000.0, 2.0, .8), Filter(Shape.PK, 640.0, 12.0, enabled = false),
            Filter(Shape.PK, 18_000.0, 10.0), Filter(db = 0.0),
        ), preamp = -10.0)
        val rate = 32_000
        val grid = EqSpectrum(rate)
        val curves = eq.filters.map(grid::curve)
        assertNull(curves[3]); assertNull(curves[4]); assertNull(curves[5])
        val sum = grid.sum(curves)
        val response = eq.prepare(rate)
        assertTrue(frequencies[sum.lastIndex] < rate / 2 && frequencies[sum.size] >= rate / 2)
        assertEquals(-3.0, sum.first(), .1)
        assertEquals(2.0, sum.last(), .1)
        for (i in sum.indices) assertEquals(response.db(frequencies[i]), sum[i], 1e-9)
    }
}
