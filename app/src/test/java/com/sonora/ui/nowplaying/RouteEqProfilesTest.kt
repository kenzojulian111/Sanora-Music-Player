package com.sonora.ui.nowplaying

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import com.sonora.audio.HardwareDeviceClass
import com.sonora.audio.HardwareProfile
import com.sonora.audio.RouteConfidence
import com.sonora.core.audio.EqProfiles
import com.sonora.core.audio.EqSelection
import com.sonora.core.audio.Equalizer
import com.sonora.core.audio.Filter
import com.sonora.core.audio.Shape
import com.sonora.core.audio.eqRoute
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.mock

class RouteEqProfilesTest {
    private val values = mutableMapOf<String, Any?>()
    private val editor = mock(SharedPreferences.Editor::class.java) { call ->
        when (call.method.name) {
            "putInt", "putString", "putBoolean" -> {
                values[call.arguments[0] as String] = call.arguments[1]
                call.mock
            }
            "commit" -> true
            "apply" -> null
            else -> error(call.method.name)
        }
    }
    private val prefs = mock(SharedPreferences::class.java) { call ->
        when (call.method.name) {
            "edit" -> editor
            "contains" -> values.containsKey(call.arguments[0] as String)
            "getInt", "getString", "getBoolean" -> values[call.arguments[0] as String] ?: call.arguments[1]
            else -> error(call.method.name)
        }
    }
    private val context = mock(Context::class.java) { call ->
        check(call.method.name == "getSharedPreferences" && call.arguments[0] == "equalizer_v1")
        prefs
    }
    private val usb = HardwareProfile(11, HardwareDeviceClass.USB_DAC, "USB audio", emptyList(), emptyList(),
        deviceType = AudioDeviceInfo.TYPE_USB_DEVICE, productName = "AB13X USB Audio", confidence = RouteConfidence.ROUTED)
    private val bluetooth = usb.copy(deviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        deviceClass = HardwareDeviceClass.WIRELESS_OR_DIGITAL, productName = "BT-200", eqEndpoint = "port-12")
    private val wired = usb.copy(deviceType = AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        deviceClass = HardwareDeviceClass.WIRED_ANALOG, eqEndpoint = "jack")
    private val bass = EqSelection(2, true, Equalizer(listOf(Filter(Shape.LSC, 96.0, 2.25)), -3.0))
    private val neutral = EqSelection(3, false, Equalizer(listOf(Filter(Shape.PK, 670.0, -2.0))))

    @Test fun independentSlotsPersistPerOutputIncludingDisabledProfiles() {
        val writer = RouteEqProfiles(context)
        assertTrue(writer.save(usb, bass))
        assertTrue(writer.save(bluetooth, neutral))
        assertTrue(writer.save(wired, bass.copy(slot = 1)))
        assertTrue(writer.save(usb, neutral))
        val reader = RouteEqProfiles(context)
        assertEquals(neutral, reader.load(usb))
        assertEquals(bass.copy(enabled = false), reader.load(usb, 2))
        assertEquals(neutral, reader.load(bluetooth))
        assertEquals(bass.copy(slot = 1), reader.load(wired.copy(deviceId = 20, productName = "Different cable")))
        assertThrows(IllegalArgumentException::class.java) { reader.save(wired, bass.copy(slot = 4)) }
    }

    @Test fun reconnectCopiesAllSlotsToRendererWithoutOverwritingKnownEndpoints() {
        for (device in listOf(usb, bluetooth)) {
            val writer = RouteEqProfiles(context)
            writer.save(device, neutral)
            writer.save(device, bass)
            val next = device.copy(deviceId = 22, eqEndpoint = "port-22", productName = "  "+device.productName.uppercase())
            val reader = RouteEqProfiles(context)
            assertEquals(bass, reader.load(next))
            assertEquals(neutral, reader.load(next, 3))
            assertEquals(bass, EqProfiles(context).load(checkNotNull(next.eqRoute)))
            reader.save(next, neutral)
            assertEquals(bass, reader.load(device))
            assertEquals(neutral, reader.load(next.copy(deviceId = 23, eqEndpoint = "port-23")))
        }
    }

    @Test fun unresolvedGenericAndUnrelatedDevicesDoNotInheritEq() {
        val writer = RouteEqProfiles(context)
        assertTrue(writer.save(usb, bass))
        val candidate = usb.copy(confidence = RouteConfidence.CANDIDATE)
        assertFalse(writer.save(candidate, neutral))
        assertEquals(EqSelection(), writer.load(candidate))
        assertEquals(EqSelection(), writer.load(usb.copy(isSink = false)))
        val another = usb.copy(deviceId = 23, eqEndpoint = "port-23", productName = "AB13X USB Audio Pro")
        assertEquals(EqSelection(), writer.load(another))
        val generic = another.copy(productName = "USB audio device")
        writer.save(generic, neutral)
        assertEquals(EqSelection(), writer.load(generic.copy(eqEndpoint = "port-24")))
        assertEquals(EqSelection(), writer.load(wired))
        assertEquals(bass, writer.load(usb))
    }

    @Test fun apoHandlesSupportedShapesAndRejectsUnsafeOrOversizedImports() {
        val text = """
            Preamp: -4.5 dB
            Filter 1: ON LSC Fc 105 Hz Gain 3 dB Q 0.7
            Filter 2: ON PK Fc 1000 Hz Gain -1.5 dB Q 1.41
            Filter 3: OFF HSC Fc 10000 Hz Gain 1 dB Q 0.7
        """.trimIndent()
        val parsed = Equalizer.parse(text)
        assertEquals(-4.5, parsed.preamp, 0.0)
        assertEquals(listOf(Shape.LSC, Shape.PK, Shape.HSC), parsed.filters.map { it.shape })
        assertFalse(parsed.filters.last().enabled)
        assertEquals(parsed, Equalizer.parse(parsed.apo()))
        val bands = (1..15).joinToString("\n") { "Filter $it: ON PK Fc 400 Hz Gain 1 dB Q 1" }
        assertEquals(15, Equalizer.parse(bands).filters.size)
        for (bad in listOf(bands + "\nFilter 16: ON PK Fc 400 Hz Gain -1 dB Q 2",
            text.replace("-4.5", "1.0"), text.replace("PK", "BAD"), text.replace("1.41", "NaN"))) {
            assertThrows(IllegalArgumentException::class.java) { Equalizer.parse(bad) }
        }
    }
}
