package com.sonora.core.audio.usb

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbToneReportTest {
    private val full = intArrayOf(60000, 7500, 7500, 0, 0, 0, 0, 0, -1, 1, 0)
    private fun report(raw: IntArray = full, after: UsbFdCount? = UsbFdCount(250, 0),
                       finished: Boolean = true, stop: Boolean = false, detached: Boolean = false,
                       failure: String? = null) = UsbToneCounters(raw).report(
        -40, "Volume GET_CUR = 0.0 dB", UsbFdCount(247, 0), after, finished, stop, detached, failure,
    )

    @Test fun transportPassRequiresFullDurationAndStableDeviceFds() {
        val text = report()
        for (line in listOf("Transport PASS", "-40 dB", "Elapsed 60.000", "192 B/pkt", "completed 7500",
            "Process FD 247 → 250", "USB FD 0 → 0", "SCHED_FIFO errno=1 · nice -19 OK", "Volume GET_CUR = 0.0 dB")) {
            assertTrue(line, text.contains(line))
        }
        assertTrue(report(after = null).contains("FD check unavailable"))
        assertTrue(report(after = UsbFdCount(250, 1)).contains("USB FD count changed"))
        assertTrue(report(failure = "alt=0 failed").contains("FAIL"))
        for (i in listOf(0, 1, 2, 3, 4, 5, 6, 7, 10)) {
            assertTrue(report(raw = full.clone().apply { this[i]++ }).contains("FAIL"))
        }
    }

    @Test fun liveCountersAndStoppedSessionNeverClaimAFullRun() {
        val running = intArrayOf(80, 18, 10, 0, 0, 0, 0, 8, 1, 0, 0)
        val text = report(running, UsbFdCount(248, 1), finished = false)
        assertTrue(text.contains("Running") && text.contains("In flight 8") && text.contains("Elapsed 0.080"))
        assertTrue(text.contains("SCHED_FIFO priority 1") && !text.contains("FD count changed"))
        assertTrue(report(running, finished = false, stop = true).contains("Stopping"))
        val drained = report(intArrayOf(164, 21, 21, 0, 0, 0, 0, 0, 1, 0, 0), stop = true)
        assertTrue(drained.contains("Stopped"))
        assertFalse(drained.contains("PASS"))
    }

    @Test fun unplugExposesAnyUnconfirmedCancellationsAndCleanupErrors() {
        val text = report(intArrayOf(8, 8, 1, 0, 5, 0, 0, 2, -1, -13, -19),
            detached = true, failure = "ISO OUT failed · errno=19")
        for (line in listOf("Detached", "cancelled 5", "Unreaped at close 2", "DISCARDURB errno=19",
            "nice -19 errno=13", "ISO OUT failed · errno=19")) assertTrue(line, text.contains(line))
        assertFalse(text.contains("PASS"))
    }
}
