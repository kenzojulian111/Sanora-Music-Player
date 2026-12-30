package com.sonora.playback

import com.sonora.core.audio.DeviceSettings
import com.sonora.core.audio.OutputBackend
import com.sonora.ui.nowplaying.withMixerPolicy
import org.junit.Assert.*
import org.junit.Test

class OutputBackendControllerTest {
    @Test fun autoKeepsItsPolicyWhenTheNegotiatorOpensCustomUsb() {
        val controller = OutputBackendController()
        controller.restore(OutputBackend.AAudio)
        controller.report("AAudio")
        val request = checkNotNull(controller.begin(OutputBackend.Auto))
        controller.report("USB isochronous")
        controller.finish(request)
        assertEquals(OutputBackend.Auto, controller.state.value.selectedBackend)
        assertEquals("USB isochronous", controller.state.value.activeBackend)
        assertEquals(OutputBackend.DirectPcm, controller.state.value.activeBackend.nativeBackend())
    }
    @Test fun selectorHighlightsPendingRequestAndIgnoresStaleCompletions() {
        val controller = OutputBackendController()
        val ui = controller.state
        controller.report("AAudio")
        val first = checkNotNull(controller.begin(OutputBackend.DirectPcm))
        assertEquals(OutputBackend.DirectPcm, ui.value.selectedBackend)
        assertEquals("AAudio", ui.value.activeBackend)
        assertTrue(ui.value.isSwitching)
        controller.restore(OutputBackend.Auto)
        assertEquals(OutputBackend.DirectPcm, ui.value.selectedBackend)
        controller.finish(first, "Output refused")
        assertEquals(OutputBackend.AAudio, ui.value.selectedBackend)
        val second = checkNotNull(controller.begin(OutputBackend.Auto))
        controller.finish(first)
        assertTrue(ui.value.isSwitching)
        controller.finish(second)
        assertEquals(OutputBackend.Auto, ui.value.selectedBackend)
        assertFalse(ui.value.isSwitching)
    }

    @Test fun mixerSwitchDoesNotChangeBitPerfectOrBackendPreferences() {
        val settings = DeviceSettings("headphones", locked = false, backend = OutputBackend.AAudio)
        val on = settings.withMixerPolicy(true)
        assertTrue(on.mixerFree)
        assertFalse(on.locked)
        assertEquals(settings, on.withMixerPolicy(false))
    }
}
