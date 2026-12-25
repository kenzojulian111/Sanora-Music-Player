package com.sonora.core.audio.usb

import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class UsbToneSessionTest {
    private val target = UsbProbeTarget.select(UsbAudioDescriptorParser.parse(ab13xDescriptors()))
    private val claims = listOf("verify", "driver 1", "driver 0", "claim 1 true", "claim 0 true", "measure")
    private val setup = listOf("alt 1", "set rate", "get rate", "get mute", "get volume")
    private val cleanup = listOf("release 0", "release 1", "restore 0", "restore 1", "close")

    private class FakePort(
        private val measured: UsbSpeed = UsbSpeed.FULL,
        private val streamResult: Int = 0,
        private val onEvent: (String) -> Unit = {},
    ) : UsbTonePort {
        val events = mutableListOf<String>()
        private fun event(name: String) {
            events += name
            onEvent(name)
        }

        override fun verifyDevice() = event("verify")
        override fun hasAudioDriver(number: Int): Boolean {
            event("driver $number")
            return true
        }
        override fun claim(number: Int, detachAudio: Boolean) = event("claim $number $detachAudio")
        override fun speed(): String = throw AssertionError("Must measure the speed of the opened FD")
        override fun measure(): UsbSpeedMeasurement {
            event("measure")
            return UsbSpeedMeasurement(measured, "simulated")
        }
        override fun selectAlt(alt: Int) = event("alt $alt")
        override fun writeRate(request: UsbRateWrite): Int {
            event("set rate")
            return request.payload.size
        }
        override fun read(request: UsbControlRead): ByteArray = when (request) {
            UsbControlRead(0xA2, 0x81, 0x0100, 0x0003, 3) -> byteArrayOf(-128, -69, 0).also { event("get rate") }
            UsbControlRead(0xA1, 0x81, 0x0100, 0x0200, 1) -> byteArrayOf(0).also { event("get mute") }
            UsbControlRead(0xA1, 0x81, 0x0200, 0x0200, 2) -> byteArrayOf(0, 0).also { event("get volume") }
            else -> throw AssertionError("Unexpected control transfer $request")
        }
        override fun stream(gainDb: Int): Int {
            event("stream $gainDb")
            return streamResult
        }
        override fun release(number: Int) = event("release $number")
        override fun restore(number: Int) = event("restore $number")
        override fun close() = event("close")
    }

    private fun runSession(port: FakePort, detached: () -> Boolean = { false }, checkRunning: () -> Unit = {}) =
        UsbToneSession.run(port, target, -35, checkRunning, detached, StringBuilder())

    @Test fun normalCompletionRestoresIdleAltBeforeReleasingBothInterfacesAndClosingOnce() {
        val port = FakePort()
        runSession(port)
        assertEquals(claims + setup + "stream -35" + "alt 0" + cleanup, port.events)
    }

    @Test fun gainOutsideTheThreeTestChoicesFailsBeforeAnyClaim() {
        for (gain in listOf(-41, -34, -25, 0, 10)) {
            val port = FakePort()
            assertThrows(IllegalArgumentException::class.java) {
                UsbToneSession.run(port, target, gain, {}, { false }, StringBuilder())
            }
            assertEquals(listOf("close"), port.events)
        }
    }

    @Test fun wrongOrUnmeasuredBusSpeedPreventsAltSelectionAndWrites() {
        for (speed in listOf(UsbSpeed.UNKNOWN, UsbSpeed.LOW, UsbSpeed.HIGH, UsbSpeed.SUPER)) {
            val port = FakePort(measured = speed)
            assertThrows(IllegalStateException::class.java) { runSession(port) }
            assertEquals(claims + cleanup, port.events)
        }
    }

    @Test fun setupFailureResetsAltAndPreventsAllFurtherTransfers() {
        for (step in setup) {
            val port = FakePort { if (it == step) error("Control stalled") }
            assertThrows(IllegalStateException::class.java) { runSession(port) }
            assertEquals(claims + setup.take(setup.indexOf(step) + 1) + "alt 0" + cleanup, port.events)
        }
    }

    @Test fun stopDuringSetupSkipsRemainingControlsAndStillRestoresIdleAlt() {
        for (step in setup) {
            var stopped = false
            val port = FakePort { if (it == step) stopped = true }
            assertThrows(CancellationException::class.java) {
                runSession(port) { if (stopped) throw CancellationException("Stop") }
            }
            assertEquals(claims + setup.take(setup.indexOf(step) + 1) + "alt 0" + cleanup, port.events)
        }
    }

    @Test fun cancellationWhileStreamingStillReturnsAttachedInterfaceToZeroBandwidth() {
        val port = FakePort { if (it == "stream -35") throw CancellationException("Stop") }
        assertThrows(CancellationException::class.java) { runSession(port) }
        assertEquals(claims + setup + "stream -35" + "alt 0" + cleanup, port.events)
    }

    @Test fun nativeStreamFailureCleansUpBeforePropagating() {
        val port = FakePort(streamResult = -5)
        assertThrows(IllegalStateException::class.java) { runSession(port) }
        assertEquals(claims + setup + "stream -35" + "alt 0" + cleanup, port.events)
    }

    @Test fun unplugDuringStreamSkipsAltResetAndStillReleasesRestoresAndCloses() {
        var gone = false
        val port = FakePort(streamResult = -19) { if (it == "stream -35") gone = true }
        assertThrows(IllegalStateException::class.java) { runSession(port, detached = { gone }) }
        assertEquals(claims + setup + "stream -35" + cleanup, port.events)
    }

    @Test fun unplugAfterRateWriteNeverReadsFromTheDetachedDevice() {
        var gone = false
        val port = FakePort { if (it == "set rate") gone = true }
        assertThrows(CancellationException::class.java) {
            runSession(port, detached = { gone }) { if (gone) throw CancellationException("Detached") }
        }
        assertEquals(claims + listOf("alt 1", "set rate") + cleanup, port.events)
    }

    @Test fun idleAltRestoreFailureCannotPreventReleaseOrClose() {
        val port = FakePort { if (it == "alt 0") error("Alt reset failed") }
        assertThrows(IllegalStateException::class.java) { runSession(port) }
        assertEquals(claims + setup + "stream -35" + "alt 0" + cleanup, port.events)
    }
}
