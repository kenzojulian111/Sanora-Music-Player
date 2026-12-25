package com.sonora.ui.nowplaying

import android.media.AudioDeviceInfo
import com.sonora.audio.HardwareDeviceClass
import com.sonora.audio.HardwareProfile
import com.sonora.core.audio.Filter
import com.sonora.core.audio.Shape
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AutoEqIndexTest {
    @get:Rule val folder = TemporaryFolder()

    private companion object {
        val index by lazy {
            val asset = listOf(File("src/main/assets/autoeq/index.json"), File("app/src/main/assets/autoeq/index.json"))
                .first { it.isFile }
            AutoEqIndex.parse(asset.readText())
        }
    }

    @Test fun bundledParametricEqIsAvailableWithoutNetwork() {
        assertTrue(index.models.size > 6_000)
        assertTrue(index.brands.size > 600)
        assertEquals(index.models.size, index.brands.values.sum())
        val hd600 = index.models.single { it.name == "Sennheiser HD 600" }
        assertEquals("oratory1990/over-ear", hd600.source)
        val offline = AutoEqFiles(folder.root, index) { _, _ -> error("Unexpected network request") }
        val preset = offline.preset(hd600)
        assertEquals(10, preset.filters.size)
        assertEquals(-6.3, preset.preamp, 0.0)
        assertEquals(Filter(Shape.LSC, 105.0, 6.5, .7), preset.filters.first())
    }

    private fun device(type: Int, descriptor: String) = HardwareProfile(
        42, HardwareDeviceClass.WIRELESS_OR_DIGITAL, descriptor, emptyList(), emptyList(),
        deviceType = type, productName = descriptor,
    )

    @Test fun onlyExactConnectedUsbAndBluetoothProductNamesAreSuggested() {
        val bt = device(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, " WH-1000XM5 ")
        assertEquals("Sony WH-1000XM5", index.suggestion(bt)?.name)
        val usb = device(AudioDeviceInfo.TYPE_USB_HEADSET, "sony wh-1000xm5")
        assertEquals("Sony WH-1000XM5", index.suggestion(usb)?.name)
        assertNull(index.suggestion(bt.copy(deviceId = 0)))
        assertNull(index.suggestion(bt.copy(productName = "")))
        assertNull(index.suggestion(bt.copy(productName = "WH-1000XM")))
        assertNull(index.suggestion(usb.copy(productName = "Sony WH-1000XM5 and DAC")))
        assertNull(index.suggestion(bt.copy(deviceType = AudioDeviceInfo.TYPE_HDMI)))
        assertNull(index.suggestion(bt.copy(deviceType = AudioDeviceInfo.TYPE_WIRED_HEADPHONES)))
    }

    @Test fun ambiguousShortDescriptorDoesNotChooseAnArbitraryBrand() {
        val duplicates = AutoEqIndex.parse("""{
            "schema":1,"revision":"0000000000000000000000000000000000000000","sources":["test"],
            "brands":{"BrandA":[["BrandA One",0]],"BrandB":[["BrandB One",0]]}
        }""")
        assertNull(duplicates.suggestion(device(AudioDeviceInfo.TYPE_USB_DEVICE, "One")))
    }

    @Test fun incompletePresetDoesNotPoisonCacheAndSuccessfulRetrySurvivesRestart() {
        val model = index.models.single { it.name == "1Custom SA02" }
        val invalid = AutoEqFiles(folder.root, index) { _, _ -> "Preamp: -6.0 dB" }
        assertThrows(IllegalArgumentException::class.java) { invalid.preset(model) }
        val files = AutoEqFiles(folder.root, index) { url, _ ->
            assertTrue(url.endsWith("/crinacle/711%20in-ear/1Custom%20SA02/1Custom%20SA02%20ParametricEQ.txt"))
            "Preamp: -6.0 dB\nFilter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70"
        }
        val result = files.preset(model)
        assertEquals(Filter(Shape.LSC, 105.0, 5.5, .7), result.filters.single())
        val offline = AutoEqFiles(folder.root, index) { _, _ -> error("Expected a cache hit") }
        assertEquals(result, offline.preset(model))
    }

    @Test fun measurementUsesRawColumnAndOwnCacheIndependentlyOfPreset() {
        val hd600 = index.models.single { it.name == "Sennheiser HD 600" }
        val files = AutoEqFiles(folder.root, index) { url, _ ->
            assertTrue(url.endsWith("/Sennheiser%20HD%20600/Sennheiser%20HD%20600.csv"))
            // Columns from the pinned oratory1990 HD 600 result.
            "frequency,raw,smoothed\n20.00,-7.88,-7.89\n998.46,-0.01,0.00\n1008.44,0.05,0.04\n19955.54,-10.58,-7.61"
        }
        val curve = files.measurement(hd600)
        assertEquals("Sennheiser", curve.brand)
        assertEquals(hd600.name, curve.model)
        assertEquals(-7.88, curve.points.first().left, 0.0)
        assertNotNull(curve.sample(1000.0))
        val offline = AutoEqFiles(folder.root, index) { _, _ -> error("Expected a cache hit") }
        assertEquals(curve, offline.measurement(hd600))
    }
}
