package com.sonora.core.audio

import com.sonora.audio.*
import org.junit.Assert.*
import org.junit.Test

class EqualizerTest {
    @Test fun centersAndShelves() {
        for(rate in listOf(44100,96000,192000,384000)) for(shape in Shape.entries) {
            val f=Filter(shape,1000.0,6.0,.707)
            val r=Equalizer(listOf(f)).prepare(rate)
            assertEquals(if(shape==Shape.PK) 6.0 else 3.0,r.db(1000.0),1e-6)
            assertEquals(if(shape==Shape.LSC) 6.0 else 0.0,r.db(0.0),1e-6)
            assertEquals(if(shape==Shape.HSC) 6.0 else 0.0,r.db(rate*.5),1e-6)
        }
    }
    @Test fun overlapAndNyquist() {
        val f=Filter(db=6.0)
        val r=Equalizer(listOf(f,f,f.copy(hz=16000.0),f.copy(enabled=false))).prepare(32000)
        assertEquals(2,r.stages.size)
        assertEquals(-12.0,r.trim,1e-6)
        assertEquals(12,r.packet().size)
        assertTrue(r.dry in .25..1.0)
    }
    @Test fun apoRoundTrip() {
        val eq=Equalizer(Shape.entries.map { Filter(it,326.71,-3.4,.75,it!=Shape.HSC) },-5.0)
        assertEquals(eq,Equalizer.parse(eq.apo()))
        for(bad in listOf("Copy: L=R","Preamp: -3 dB", "Filter 3: ON PK Fc 5 Hz Gain 1 dB Q 1"))
            assertTrue(runCatching { Equalizer.parse(eq.apo()+bad) }.isFailure)
    }
    @Test fun gridAndErrors() {
        val text="# brand=Test\nFrequency (kHz);Left dB;Right dB\n0,1;83;87\n1;86;90\n10;86;90"
        val m=Measurement.parse("i.csv",text)
        assertEquals("Test",m.brand)
        assertEquals(512,m.grid().size)
        assertNull(m.grid().first())
        assertNull(m.grid().last())
        assertEquals(86.0,m.points[1].left,0.0)
        for(row in listOf("10;1;1","9;0;1","NaN;1;1","15;Infinity;1","11;0;201"))
            assertTrue(runCatching { Measurement.parse("i.csv",text+"\n"+row) }.exceptionOrNull()?.message.orEmpty().contains("Row 6"))
    }
    @Test fun reproducibleAutoEq() {
        val m=Measurement.parse("sample.txt","Hz,dB\n20,-7\n200,-4\n1000,0\n6000,4\n13000,-9\n20000,-8")
        fun solve()=autoEq(m,null,48000,2.5,1.0)
        val eq=solve()
        assertEquals(eq,solve())
        assertTrue(eq.filters.size in 1..10)
        val r=eq.prepare(48000)
        assertTrue(r.db(100.0)>0)
        assertTrue(frequencies.filter { it>10000 }.all { r.db(it)<=2.50001 })
        assertTrue(frequencies.all { r.db(it)+r.trim<=-.999 })
    }
    @Test fun routeIdentity() {
        val p=HardwareProfile(4,HardwareDeviceClass.USB_DAC,"Same",emptyList(),emptyList())
        assertNull(p.eqRoute)
        val routed=p.copy(confidence=RouteConfidence.ROUTED)
        assertNotEquals(routed.eqRoute,routed.copy(eqEndpoint="custom").eqRoute)
    }
}
