package com.sonora.playback

import android.media.AudioManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackInterruptionsTest {
    @Test fun usbInterruptionsRequireExplicitPlayAndOldFocusCallbacksCannotTouchNewPlayback() {
        for (change in listOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)) {
            val listeners = mutableListOf<(Int) -> Unit>()
            var paused = 0
            var released = 0
            val lease = PlaybackFocusLease(request = { listener ->
                listeners.add(listener)
                return@PlaybackFocusLease { released++ }
            }, directUsb = { true }, suppress = { fail("USB cannot resume via a delayed gain") }, pause = { paused++ })
            assertTrue(lease.acquire())
            assertTrue(lease.acquire())
            val old = listeners.single()
            old(change)
            old(AudioManager.AUDIOFOCUS_GAIN)
            assertNull(lease.listener)
            assertEquals(1, paused)
            assertEquals(1, released)
            assertTrue(lease.acquire())
            old(AudioManager.AUDIOFOCUS_LOSS)
            old(AudioManager.AUDIOFOCUS_GAIN)
            assertEquals(1, paused)
            assertEquals(1, released)
            lease.abandon()
            lease.abandon()
            assertEquals(2, released)
        }
    }

    @Test fun androidTransientResumesOnceUnlessUsbTookOverOrUserPaused() {
        var usb = false
        var paused = 0
        val changes = mutableListOf<Boolean>()
        val focus = PlaybackFocusLease({ {} }, { usb }, changes::add) { paused++ }
        assertTrue(focus.acquire())
        val event = requireNotNull(focus.listener)
        repeat(2) { event(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) }
        repeat(2) { event(AudioManager.AUDIOFOCUS_GAIN) }
        assertEquals(listOf(true, false), changes)
        event(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        usb = true
        event(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(1, paused)
        usb = false
        assertTrue(focus.acquire())
        val newer = requireNotNull(focus.listener)
        newer(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        focus.abandon()
        newer(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(listOf(true, false, true, true), changes)
    }

    @Test fun deniedFocusDoesNotCreateAPlayableLease() {
        var delayed: ((Int) -> Unit)? = null
        val focus = PlaybackFocusLease({ delayed = it; null }, { true }, { fail() }, { fail() })
        assertFalse(focus.acquire())
        assertNull(focus.listener)
        delayed?.invoke(AudioManager.AUDIOFOCUS_GAIN)
        delayed?.invoke(AudioManager.AUDIOFOCUS_LOSS)
    }

    @Test fun onlySameAttachmentGrantOrExplicitPolicyCanCarryPlaybackIntent() {
        assertFalse(requiresUsbPause(null, -7, false, true))
        assertFalse(requiresUsbPause(-7, 7, false, true))
        assertFalse(requiresUsbPause(7, 7, false, true))
        assertFalse(requiresUsbPause(7, null, true, true))
        assertFalse(requiresUsbPause(7, null, false, false))
        assertTrue(requiresUsbPause(7, null, false, true))
        assertTrue(requiresUsbPause(-7, null, false, false))
        assertTrue(requiresUsbPause(7, -7, false, false))
        assertTrue(requiresUsbPause(7, 8, false, false))
        assertTrue(requiresUsbPause(-7, 8, false, false))
    }

    @Test fun wakeFollowsPlaybackAndAllowsBoundedDrainAndImmediateServiceTeardown() = runTest {
        val playing = MutableStateFlow(false)
        val busy = MutableStateFlow(true)
        val acquired = mutableListOf<Long>()
        var released = 0
        val lease = backgroundScope.launch {
            retainPlaybackWake(playing, busy, { acquired += it }, { released++ })
        }
        runCurrent()
        assertTrue(acquired.isEmpty())
        playing.value = true
        runCurrent()
        advanceTimeBy(25 * 60_000)
        runCurrent()
        assertEquals(listOf(1_800_000L, 1_800_000L), acquired)
        playing.value = false
        advanceTimeBy(100)
        assertEquals(0, released)
        busy.value = false
        runCurrent()
        assertEquals(1, released)
        busy.value = true
        playing.value = true
        runCurrent()
        playing.value = false
        advanceTimeBy(1_999)
        assertEquals(1, released)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, released)
        playing.value = true
        runCurrent()
        lease.cancelAndJoin()
        assertEquals(3, released)
    }
}
