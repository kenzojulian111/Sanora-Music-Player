package com.sonora.playback

import android.view.KeyEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhysicalMediaButtonsTest {


    @Test fun mediaDownExecutesOnceWithOrWithoutUsbAndOnlyActiveUsbTakesVolume() = runTest {
        for (usb in listOf(true, false)) {
            val actions = mutableListOf<ButtonAction>()
            val keys = PhysicalMediaButtons(this, { usb }) { actions += it }
            val media = mapOf(
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to ButtonAction.TOGGLE,
                KeyEvent.KEYCODE_MEDIA_PLAY to ButtonAction.PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE to ButtonAction.PAUSE,
                KeyEvent.KEYCODE_MEDIA_STOP to ButtonAction.STOP,
                KeyEvent.KEYCODE_MEDIA_NEXT to ButtonAction.NEXT,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS to ButtonAction.PREVIOUS,
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to ButtonAction.FORWARD,
                KeyEvent.KEYCODE_MEDIA_REWIND to ButtonAction.REWIND,
            )
            val volume = mapOf(
                KeyEvent.KEYCODE_VOLUME_UP to ButtonAction.LOUDER,
                KeyEvent.KEYCODE_VOLUME_DOWN to ButtonAction.QUIETER,
                KeyEvent.KEYCODE_VOLUME_MUTE to ButtonAction.TOGGLE_MUTE,
            )
            for (code in (media + volume).keys) {
                val expected = usb || code in media
                // Duplicate delivery across the receiver/session boundary, autorepeat and UP.
                repeat(2) { assertEquals(expected, keys.key(code, KeyEvent.ACTION_DOWN, 0, 123L, 4)) }
                assertEquals(expected, keys.key(code, KeyEvent.ACTION_DOWN, 1, 123L, 4))
                assertEquals(expected, keys.key(code, KeyEvent.ACTION_UP, 0, 123L, 4))
            }
            assertFalse(keys.key(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0, 123L, 4))
            assertEquals(media.values.toList() + if (usb) volume.values.toList() else emptyList(), actions)
        }
    }

    @Test fun headsetClicksDebounceAt380msOnBothRoutesAndDropRepeatsAndLongPress() = runTest {
        val events = mutableListOf<ButtonAction>()
        var active = true
        val keys = PhysicalMediaButtons(this, { active }) { events += it }
        fun click(at: Long, repeat: Int = 0, cancelled: Boolean = false) =
            keys.key(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.ACTION_DOWN, repeat, at, 7, cancelled)
        click(1)
        click(1) // same DOWN through a second ingress
        advanceTimeBy(379)
        runCurrent()
        assertTrue(events.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(ButtonAction.TOGGLE), events)
        click(400)
        advanceTimeBy(379)
        click(779)
        advanceTimeBy(380)
        runCurrent()
        assertEquals(ButtonAction.NEXT, events.last())
        active = false
        click(1200); click(1280); click(1360)
        advanceTimeBy(400)
        runCurrent()
        assertEquals(listOf(ButtonAction.TOGGLE, ButtonAction.NEXT, ButtonAction.PREVIOUS), events)
        click(1800)
        click(1800, repeat = 1)
        click(2200, cancelled = true)
        click(2400)
        keys.reset() // service release cancels queued actions
        advanceTimeBy(400)
        runCurrent()
        assertEquals(3, events.size)
    }



    @Test fun delayedDispatchDoesNotMergeGesturesSeparatedByTheDeadlineOrDifferentDevices() = runTest {
        val actions = mutableListOf<ButtonAction>()
        val keys = PhysicalMediaButtons(this, { true }) { actions += it }
        for ((stamp, id) in listOf(100L to 1, 480L to 1, 520L to 2)) {
            keys.key(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.ACTION_DOWN, 0, stamp, id)
        }
        advanceTimeBy(380)
        runCurrent()
        assertEquals(List(3) { ButtonAction.TOGGLE }, actions)
    }


}
