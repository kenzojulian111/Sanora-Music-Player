package com.sonora.core.audio.usb

import com.sonora.core.audio.SourceStreamInfo
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbMusicSessionTest {
    private val d = UsbAudioDescriptorParser.parse(ab13xDescriptors())
    private val info = UsbAudioDeviceInfo(7, 0x001F, 0x0B21, null, null, null, true, d, UsbSpeed.FULL)
    private val choice = requireNotNull(UsbRatePlan.choose(info, 48_000))
    private val claims = listOf("open", "verify", "driver 1", "driver 0", "claim 1", "claim 0", "measure")
    private val setup = listOf("IF 1 alt 1", "SET 3", "GET 3", "mute", "volume")
    private val cleanup = listOf("release 0", "release 1", "restore 0", "restore 1", "close")

    private class FakePort(private val onEvent: (String) -> Unit = {}) : UsbMusicPort {
        val events = mutableListOf<String>()
        val writes = mutableListOf<UsbMusicRateSet>()
        val closed = mutableListOf<Pair<String, Boolean>>()
        val log = StringBuilder()
        var measured = UsbSpeed.FULL
        var written = 3
        var readback: ByteArray? = null
        var volume = byteArrayOf(0, 0)
        var detached = false
        override val fd = 85
        fun event(name: String) {
            events += name
            onEvent(name)
        }
        override fun verifyDevice() = event("verify")
        override fun hasAudioDriver(number: Int): Boolean {
            event("driver $number")
            return true
        }
        override fun claim(number: Int, detachAudio: Boolean) {
            assertTrue(detachAudio)
            event("claim $number")
        }
        override fun speed(): String = throw AssertionError("Expected measured bus speed")
        override fun measure(): UsbSpeedMeasurement {
            event("measure")
            return UsbSpeedMeasurement(measured, "synthetic")
        }
        override fun selectAlt(number: Int, alt: Int) = event("IF $number alt $alt")
        override fun writeRate(rate: UsbMusicRateSet): Int {
            writes += rate
            event("SET ${rate.index}")
            return written
        }
        override fun read(request: UsbControlRead): ByteArray {
            val ep = writes.single().index
            return when (request) {
                UsbControlRead(0xA2, 0x81, 0x0100, ep, 3) -> {
                    event("GET $ep")
                    readback ?: writes.single().payload.copyOf()
                }
                UsbControlRead(0xA1, 0x81, 0x0100, 0x0200, 1) -> byteArrayOf(0).also { event("mute") }
                UsbControlRead(0xA1, 0x81, 0x0200, 0x0200, 2) -> volume.also { event("volume") }
                else -> throw AssertionError("Unexpected transfer $request")
            }
        }
        override fun release(number: Int) = event("release $number")
        override fun restore(number: Int) = event("restore $number")
        override fun close() = event("close")
        override fun recordClose(reason: String, cleanupFailed: Boolean) {
            assertEquals("close", events.last())
            closed += reason to cleanupFailed
        }
    }

    private fun open(port: FakePort, device: UsbAudioDeviceInfo = info, selected: UsbRateChoice = choice,
                     guard: () -> Unit = {}) =
        UsbMusicSession.open(device, selected, port.log, guard, { port.detached }) {
            port.event("open")
            port
        }

    @Test fun ab13xOnlySetsEndpointRateAndKeepsBorrowedFdOpenUntilExplicitClose() {
        val port = FakePort()
        val session = open(port)
        assertEquals(port.fd, session.fd)
        assertEquals(claims + setup, port.events)
        with(port.writes.single()) {
            assertEquals(0x22, type)
            assertEquals(0x01, request)
            assertEquals(0x0100, value)
            assertEquals(0x03, index)
            assertArrayEquals(byteArrayOf(-128, -69, 0), payload)
        }
        assertTrue(port.log.contains("GET_CUR = 48000 Hz [80 BB 00]"))
        assertTrue(port.log.contains("Volume GET_CUR = 0.0 dB"))
        session.closeReason = "track ended"
        session.close()
        session.close()
        assertEquals(listOf("track ended" to false), port.closed)
        assertEquals(claims + setup + "IF 1 alt 0" + cleanup, port.events)
        assertTrue(port.log.contains("Released IF 0/1 · USB cleanup complete · FD closed"))
        assertThrows(IllegalStateException::class.java) { session.fd }
    }

    @Test fun playAfterTimeoutReopensSameAttachmentWithCleanControlsAndSafeGain() {
        val device = info.copy(attachmentId = 41L, read = UsbDescriptorRead.Ready(ab13xDescriptors()))
        val source = SourceStreamInfo(48_000, 24, 2, mimeType = "audio/flac")
        for (stage in listOf(2, 3)) { // No progress during playback vs timed out during stop drain.
            val previous = DirectUsbStatus(busy = true, active = true, sessionId = 7L, gainDb = -15)
            val old = FakePort()
            val failure = open(old, device).use { usbMusicFailure(-110, stage) }
            assertEquals(claims + setup + "IF 1 alt 0" + cleanup, old.events)
            val policy = UsbRoutePolicy().afterClose(device.attachmentId, failure, 600)
            assertNull(policy.reconnectMessage)
            assertEquals(if (stage == 3) 0 else 1, policy.consecutiveFailures)

            val retry = requireNotNull(policy.select(listOf(device), source))
            assertSame(device, retry.device)
            val opening = previous.opening()
            assertEquals(8L, opening.sessionId)
            assertEquals(-35, opening.gainDb)
            assertTrue(opening.busy && !opening.active)
            val fresh = FakePort()
            open(fresh, retry.device, retry.choice).use {
                assertEquals(claims + setup, fresh.events)
                assertTrue(fresh.log.contains("GET_CUR = 48000 Hz [80 BB 00]"))
            }
            assertEquals(claims + setup + "IF 1 alt 0" + cleanup, fresh.events)
            assertEquals(UsbRoutePolicy(), policy.afterClose(device.attachmentId, null, 600))
        }
    }

    @Test fun rejectStaleChoicesChangedAb13xTopologyOrMissingPermissionBeforeOpening() {
        val port = FakePort()
        val ac = requireNotNull(d.control)
        val changed = info.copy(descriptors = d.copy(control = ac.copy(featureUnits = emptyList())))
        val uac2 = info.copy(descriptors = d.copy(control = ac.copy(version = 0x0200, bcdADC = 0x0200)))
        for (bad in listOf(info.copy(hasPermission = false), info.copy(vendorId = 1), changed, uac2)) {
            assertThrows(IllegalArgumentException::class.java) { open(port, bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { open(port, selected = choice.copy(rateHz = 44_100)) }
        assertThrows(IllegalArgumentException::class.java) {
            open(port, selected = choice.copy(stream = choice.stream.copy(endpointAddress = 0x83)))
        }
        assertTrue(port.events.isEmpty())
    }

    @Test fun verifyAndPartialClaimErrorsReleaseOnlyOwnedInterfaces() {
        val stale = FakePort { if (it == "verify") error("Raw descriptors changed") }
        assertThrows(IllegalStateException::class.java) { open(stale) }
        assertEquals(listOf("open", "verify", "close"), stale.events)
        val partial = FakePort { if (it == "claim 0") error("Claim failed") }
        assertThrows(IllegalStateException::class.java) { open(partial) }
        assertEquals(claims.dropLast(1) + cleanup.drop(1), partial.events)
        val changed = FakePort().apply { measured = UsbSpeed.HIGH }
        assertThrows(IllegalStateException::class.java) { open(changed) }
        assertEquals(claims + cleanup, changed.events)
    }

    @Test fun everySetupFailureRestoresAltBeforeReleaseAndClose() {
        for (step in setup) {
            val port = FakePort { if (it == step) error("Transfer failed") }
            assertThrows(IllegalStateException::class.java) { open(port) }
            assertEquals(claims + setup.take(setup.indexOf(step) + 1) + "IF 1 alt 0" + cleanup, port.events)
        }
    }

    @Test fun wrongControlLengthOrPositiveGainIsNeverAccepted() {
        for (port in listOf(FakePort().apply { written = 2 }, FakePort().apply { readback = byteArrayOf(0) },
            FakePort().apply { volume = byteArrayOf(1, 0) })) {
            assertThrows(IllegalStateException::class.java) { open(port) }
            assertEquals(listOf("IF 1 alt 0") + cleanup, port.events.takeLast(6))
        }
    }

    @Test fun detachDuringControlOrAfterOpenSkipsAltAndClosesExactlyOnce() {
        lateinit var gone: FakePort
        gone = FakePort { if (it == "SET 3") gone.detached = true }
        assertThrows(IllegalStateException::class.java) { open(gone) }
        assertEquals(claims + setup.take(2) + cleanup, gone.events)
        val playing = FakePort()
        val session = open(playing)
        playing.detached = true
        session.close()
        session.close()
        assertEquals(claims + setup + cleanup, playing.events)
    }

    @Test fun cancelledSetupPreservesPrimaryCauseAndAttemptsCleanupEvenWhenAltResetFails() {
        val port = FakePort { if (it == "IF 1 alt 0") error("Alt reset failed") }
        val failure = assertThrows(CancellationException::class.java) {
            open(port) { if (port.events.lastOrNull() == "GET 3") throw CancellationException("Stop") }
        }
        assertTrue(failure.suppressed.single() is UsbCleanupException)
        assertEquals("Alt reset failed", failure.suppressed.single().message)
        assertEquals(claims + setup.take(3) + "IF 1 alt 0" + cleanup, port.events)
    }

    @Test fun onlyFailureWhileStillAttachedAndPermittedIsAnOpenFailure() {
        var checks = 0
        fun checked() = info.also { checks++ }
        val opened = openUsbMusicDevice(::checked) { "fd" }
        assertEquals(info to "fd", opened)
        assertEquals(1, checks)
        assertThrows(UsbOpenFailedException::class.java) {
            openUsbMusicDevice<UsbAudioDeviceInfo, String>(::checked) { null }
        }
        assertEquals(3, checks)
        val platformFailure = IllegalStateException("device busy")
        val retryable = assertThrows(UsbOpenFailedException::class.java) {
            openUsbMusicDevice<UsbAudioDeviceInfo, String>(::checked) { throw platformFailure }
        }
        assertSame(platformFailure, retryable.cause)
        assertThrows(SecurityException::class.java) {
            openUsbMusicDevice<UsbAudioDeviceInfo, String>(::checked) { throw SecurityException() }
        }
        assertThrows(CancellationException::class.java) {
            openUsbMusicDevice<UsbAudioDeviceInfo, String>(::checked) { throw CancellationException() }
        }
    }

    @Test fun revokedPermissionOrMissingDevicePreventsOpenAndRetry() {
        for (reason in listOf("USB device detached", "USB permission lost")) {
            var valid = true
            var calls = 0
            fun attempt() = openUsbMusicDevice<UsbAudioDeviceInfo, String>(
                checkedDevice = { check(valid) { reason }; info },
                openDevice = { calls++; valid = false; null },
            )
            repeat(2) {
                val e = assertThrows(IllegalStateException::class.java) { attempt() }
                assertEquals(reason, e.message)
                assertTrue(e !is UsbOpenFailedException)
            }
            assertEquals(1, calls)
        }
    }

    @Test fun cleanupFailureIsDistinctAndStillAttemptsEveryStepExactlyOnce() {
        for (failedStep in listOf("IF 1 alt 0") + cleanup) {
            val port = FakePort { if (it == failedStep) error("Failure in $it") }
            val session = open(port)
            session.closeReason = "stop"
            val failure = assertThrows(UsbCleanupException::class.java) { session.close() }
            assertEquals("Failure in $failedStep", failure.message)
            session.close()
            assertEquals(listOf("stop" to true), port.closed)
            assertEquals(claims + setup + "IF 1 alt 0" + cleanup, port.events)
        }
    }

    @Test fun secondAltSelectsItsOwnEndpointAndRequiresTheExactAdvertisedRate() {
        val out = d.playbackStreams.single()
        val second = out.copy(altSetting = 2, endpointAddress = 4,
            formats = listOf(out.formats.single().copy(sampleRates = listOf(44_100, 96_000))))
        val ac = requireNotNull(d.control)
        val multi = d.copy(device = requireNotNull(d.device).copy(productId = 9),
            interfaces = d.interfaces + UsbInterfaceDescriptor(1, 2, 1, 2, 0), streams = d.streams + second,
            control = ac.copy(featureUnits = ac.featureUnits.filter { it.id == 5 }))
        val synthetic = info.copy(productId = 9, descriptors = multi)
        val desired = requireNotNull(UsbRatePlan.choose(synthetic, 96_000))
        val port = FakePort()
        open(port, synthetic, desired).close()
        assertTrue(port.log.contains("Released IF 1 · USB cleanup complete · FD closed"))
        assertArrayEquals(byteArrayOf(0, 0x77, 1), port.writes.single().payload)
        assertEquals(listOf("open", "verify", "driver 1", "claim 1", "measure", "IF 1 alt 2", "SET 4", "GET 4",
            "IF 1 alt 0", "release 1", "restore 1", "close"), port.events)
        val wrong = FakePort().apply { readback = byteArrayOf(0x44, 0xAC.toByte(), 0) }
        assertThrows(IllegalStateException::class.java) { open(wrong, synthetic, desired) }
        assertEquals(port.events, wrong.events)
    }
}
