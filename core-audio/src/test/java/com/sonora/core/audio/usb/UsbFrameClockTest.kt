package com.sonora.core.audio.usb

import org.junit.Assert.*
import org.junit.Test

class UsbFrameClockTest {
    private fun snapshot(sent: Long, ok: Long, dropped: Long = 0) = IntArray(26).also { stats ->
        listOf(sent, ok, dropped, ok + dropped).forEachIndexed { i, count ->
            stats[18 + 2 * i] = count.toInt()
            stats[19 + 2 * i] = (count ushr 32).toInt()
        }
    }

    @Test fun headExcludesReadAheadAndOutstandingTransfers() {
        val frames = 0x1fffffff0L
        val sample = UsbFrameClock.read(5, snapshot(frames + 6144 + 384, frames, 384),
            longArrayOf(5, 0, frames + 12000, 48000, 1), 48000)!!
        assertEquals(frames, sample.completedFrames)
        assertEquals(6144L, sample.estimatedQueuedFrames)
        assertEquals(128L, sample.queueMs)
        assertEquals(1000L, sample.positionMs)
        assertTrue(sample.exactPacket)
    }

    @Test fun seekRateSwitchAndGaplessBoundaryHaveIndependentOrigins() {
        val queue = snapshot(96000, 96000)
        assertNull(UsbFrameClock.read(2, queue, longArrayOf(1, 0, 96000, 96000, 1), 96000))
        val next = UsbFrameClock.read(2, queue, longArrayOf(2, 3, 96000, 441, 0), 44100)!!
        assertEquals(3L, next.generation)
        assertEquals(10L, next.positionMs)
        assertEquals(0L, next.estimatedQueuedFrames)
        assertNull(UsbFrameClock.read(2, snapshot(1, 2), longArrayOf(2, 0, 3, 3, 0), 48000))
    }

    @Test fun exactEvidenceIsBoundedToTheRenderedPacket() {
        assertFalse(usbPayloadEvidence(true, 2, false, false).contains("VERIFIED"))
        assertTrue(usbPayloadEvidence(true, 2, false, true).contains("integer passthrough"))
        assertTrue(usbPayloadEvidence(true, 2, true, true).contains("depth limit"))
        assertTrue(usbPayloadEvidence(true, 1, false, true).contains("channel mapping"))
        assertTrue(usbPayloadEvidence(false, 2, false, true).contains("DSP mode"))
    }
}
