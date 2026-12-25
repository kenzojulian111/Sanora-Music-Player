package com.sonora.playback

import android.view.KeyEvent
import androidx.media3.common.Player
import com.sonora.core.audio.usb.DirectUsbStatus
import com.sonora.core.audio.usb.UsbVolumeState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhysicalMediaButtonsTest {
    @Test fun activeSessionClaimsOnlyRelativeUsbVolumeAndImmediatelyYieldsOnExit() {
        val active = DirectUsbStatus(enabled = true, active = true, busy = true)
        assertEquals(listOf(Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS),
            active.volumeCommands(playing = true))
        assertTrue(active.volumeCommands(playing = false).isEmpty())
        for (other in listOf(DirectUsbStatus(), active.copy(active = false), active.copy(enabled = false),
            active.copy(switching = true))) {
            assertFalse(other.ownsVolume())
            assertTrue(other.volumeCommands(playing = true).isEmpty())
        }
    }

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

    @Test fun ab13xPlayPauseIsACableClickAndDedicatedNextCancelsAPendingSingle() = runTest {
        val play = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        val next = KeyEvent.KEYCODE_MEDIA_NEXT
        val events = mutableListOf<ButtonAction>()
        val keys = PhysicalMediaButtons(this, { true }) { events += it }
        fun press(code: Int, stamp: Long) = keys.key(normalizedMediaKey(code, 0x001F, 0x0B21, true),
            KeyEvent.ACTION_DOWN, 0, stamp, 17)
        assertEquals(play, normalizedMediaKey(play, 1, 2, true))
        assertEquals(play, normalizedMediaKey(play, null, null, false))
        assertEquals(play, normalizedMediaKey(play, 0x001F, 0x0B21, false))
        press(play, 10); press(play, 140)
        advanceTimeBy(381)
        press(play, 1000); press(next, 1100)
        advanceTimeBy(381)
        press(play, 2000); press(play, 2100); press(play, 2200)
        advanceTimeBy(381)
        assertEquals(listOf(ButtonAction.NEXT, ButtonAction.NEXT, ButtonAction.PREVIOUS), events)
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

    @Test fun volumeStepsAreBoundedAndNeverSendASystemAbsoluteLevel() {
        val curve = (1..UsbVolumeState.MAX_STEP).map { UsbVolumeState.dbForStep(it) }
        assertEquals(-35, curve[UsbVolumeState.START_STEP - 1])
        assertEquals(-60, curve.first())
        assertEquals(0, curve.last())
        assertTrue(curve.zipWithNext().all { (a, b) -> b - a in 1..2 })
    }
}
