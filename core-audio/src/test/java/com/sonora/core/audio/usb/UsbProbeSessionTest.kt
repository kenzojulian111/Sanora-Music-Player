package com.sonora.core.audio.usb

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbProbeSessionTest {
    private val info = UsbAudioDeviceInfo(
        deviceId = 12, vendorId = 0x001F, productId = 0x0B21, manufacturer = null,
        product = "Generic AB13X USB Audio", serial = null, hasPermission = true,
        descriptors = UsbAudioDescriptorParser.parse(ab13xDescriptors()), attachmentId = 1,
    )
    private val target = UsbProbeTarget.select(info.descriptors)
    private val cleanup = listOf("release 0", "release 1", "restore 0", "restore 1", "close")

    private class FakePort(
        private val drivers: Set<Int> = setOf(0, 1),
        private val onEvent: (String) -> Unit = {},
    ) : UsbProbePort {
        val events = mutableListOf<String>()
        val reads = mutableListOf<UsbControlRead>()
        private fun event(name: String) {
            events += name
            onEvent(name)
        }
        override fun verifyDevice() = event("verify")
        override fun hasAudioDriver(number: Int): Boolean {
            event("driver $number")
            return number in drivers
        }
        override fun claim(number: Int, detachAudio: Boolean) = event("claim $number $detachAudio")
        override fun speed(): String {
            event("speed")
            return "USB speed Unknown · GET_SPEED=-25 (errno 25) · CONNECTINFO.slow=0"
        }
        override fun read(request: UsbControlRead): ByteArray {
            reads += request
            event("read ${reads.size}")
            // Responses are simulated. No control values were measured in the U2 dump.
            return when (request) {
                UsbControlRead(0xA2, 0x81, 0x0100, 0x0003, 3) -> byteArrayOf(-128, -69, 0)
                UsbControlRead(0xA1, 0x81, 0x0100, 0x0200, 1) -> byteArrayOf(0)
                UsbControlRead(0xA1, 0x81, 0x0200, 0x0200, 2) -> byteArrayOf(0, -20)
                UsbControlRead(0xA1, 0x82, 0x0200, 0x0200, 2) -> byteArrayOf(0, -60)
                UsbControlRead(0xA1, 0x83, 0x0200, 0x0200, 2) -> byteArrayOf(0, 0)
                UsbControlRead(0xA1, 0x84, 0x0200, 0x0200, 2) -> byteArrayOf(0, 1)
                else -> error("Unexpected transfer $request")
            }
        }
        override fun release(number: Int) = event("release $number")
        override fun restore(number: Int) = event("restore $number")
        override fun close() = event("close")
    }

    private fun runTest(
        device: UsbAudioDeviceInfo = info,
        guard: () -> Unit = {},
        count: () -> UsbFdCount? = { UsbFdCount(64, 0) },
        progress: (Int) -> Unit = {},
        open: () -> UsbProbePort,
    ) = UsbOpenReleaseTest.run(device, guard, open, count, progress)

    @Test fun twentyIndependentSessionsOnlyTouchPlaybackAndControlInOrder() {
        val ports = mutableListOf<FakePort>()
        val progress = mutableListOf<Int>()
        var snapshots = 0
        val report = runTest(
            count = {
                ports.lastOrNull()?.let { assertEquals("close", it.events.last()) }
                UsbFdCount(60 + snapshots++, 0) // Other process FDs vary independently.
            },
            progress = { progress += it },
        ) { FakePort().also { ports += it } }
        assertEquals((1..20).toList(), progress)
        assertEquals(20, ports.size)
        assertEquals(21, snapshots)
        val expected = listOf("verify", "driver 1", "driver 0", "claim 1 true", "claim 0 true", "speed") +
            (1..6).map { "read $it" } + cleanup
        ports.forEach { port ->
            assertEquals(expected, port.events)
            assertEquals(6, port.reads.distinct().size)
        }
        for (line in listOf("PASS · 20/20", "001F:0B21", "Readings ×20", "GET_SPEED=-25 (errno 25)", "48000 Hz",
            "GET_MIN = -60.0 dB", "GET_MAX = 0.0 dB", "GET_RES = 1.0 dB", "USB FD count stable")) {
            assertTrue(report, report.contains(line))
        }
        assertFalse(report.contains("Mean per cycle · n/a"))
    }

    @Test fun transientAuxiliaryDescriptorsAreReportedSeparatelyFromTheUsbDevice() {
        var snapshot = 0
        val report = runTest(count = {
            val n = snapshot++
            UsbFdCount(200 + n, 0, if (n == 3) 14 else 13, if (n == 10) 1 else 0)
        }) { FakePort() }
        assertTrue(report.contains("eventfd 13 → 13 · timerfd 0 → 0 · changed vs baseline after 2/20 cycles"))
        assertTrue(report.contains("USB FD count stable after every close"))
    }

    @Test fun permissionAndAttachmentAreCheckedBeforeOpening() {
        val denied = runTest(info.copy(hasPermission = false)) { throw AssertionError("Opened without permission") }
        assertTrue(denied.contains("FAIL · 0/20") && denied.contains("permission denied"))
        val gone = runTest(guard = { error("detached") }) { throw AssertionError("Opened after detach") }
        assertTrue(gone.contains("FAIL · 0/20") && gone.contains("detached"))
    }

    @Test fun reportsOnlyResolvedUsbfsSpeedAndPreservesRawDiagnostics() {
        fun speed(resolved: Int, get: Int, ex: Int, slow: Int) =
            UsbSpeedMeasurement.decode(intArrayOf(resolved, get, ex, slow))
        val unmeasured = speed(0, -25, -13, 0)
        assertEquals(UsbSpeed.UNKNOWN, unmeasured.speed)
        assertEquals("GET_SPEED=-25 (errno 25) · CONNINFO_EX.speed=-13 (errno 13) · CONNECTINFO.slow=0",
            unmeasured.diagnostic)
        assertEquals(UsbSpeed.LOW, speed(1, -25, -25, 1).speed)
        assertEquals(UsbSpeed.FULL, speed(2, 2, -25, 0).speed)
        assertEquals(UsbSpeed.HIGH, speed(3, -25, 3, 0).speed)
        assertEquals(UsbSpeed.UNKNOWN, speed(0, 2, 3, 0).speed)
        assertEquals(UsbSpeed.UNKNOWN, speed(99, 99, 99, 0).speed)
    }

    @Test fun openAndVerificationFailuresStopBeforeClaims() {
        val denied = runTest { error("open refused") }
        assertTrue(denied.contains("FAIL · 0/20") && denied.contains("open refused"))
        val port = FakePort { if (it == "verify") error("Descriptors changed") }
        assertTrue(runTest { port }.contains("Descriptors changed"))
        assertEquals(listOf("verify", "close"), port.events)
    }

    @Test fun masterAbsentOrChannelOnlySkipsAcAndDoesNotSubstituteMic() {
        val ac = requireNotNull(info.descriptors.control)
        for (units in listOf(ac.featureUnits.filter { it.id == 5 }, ac.featureUnits.map {
            if (it.id == 2) it.copy(controls = listOf(0, 3, 3)) else it
        })) {
            val d = info.descriptors.copy(control = ac.copy(featureUnits = units))
            val port = FakePort()
            UsbProbeSession(port).use { it.query(UsbProbeTarget.select(d), {}, StringBuilder()) }
            assertEquals(listOf("verify", "driver 1", "claim 1 true", "speed", "read 1", "release 1", "restore 1", "close"), port.events)
            assertEquals(0xA2, port.reads.single().type)
        }
    }

    @Test fun unboundStreamIsClaimedWithoutDetachingAndNeverRebound() {
        val port = FakePort(setOf(0))
        val session = UsbProbeSession(port)
        session.use { it.query(target, {}, StringBuilder()) }
        session.close()
        assertThrows(IllegalStateException::class.java) { session.query(target, {}, StringBuilder()) }
        assertTrue(port.events.contains("claim 1 false"))
        assertEquals(listOf("release 0", "release 1", "restore 0", "close"), port.events.takeLast(4))
        assertEquals(1, port.events.count { it == "close" })
    }

    @Test fun detachDuringClaimOrQueryInterruptsFurtherTransfersButRunsCleanup() {
        for (cut in listOf("claim 1 true", "read 1", "read 4", "read 6")) {
            var attached = true
            val port = FakePort { if (it == cut) attached = false }
            val report = runTest(guard = { check(attached) { "detached" } }) { port }
            assertTrue(report, report.contains("FAIL · 0/20") && report.contains("detached"))
            val tail = if (cut.startsWith("claim")) listOf("release 1", "restore 1", "close") else cleanup
            assertEquals(tail, port.events.dropWhile { it != cut }.drop(1))
        }
    }

    @Test fun failedDisconnectClaimRestoresPossiblyDetachedDriverAndOnlyReleasesClaimedInterfaces() {
        val port = FakePort { if (it == "claim 0 true") error("claim failed") }
        val report = runTest { port }
        assertTrue(report.contains("FAIL · 0/20") && report.contains("claim failed"))
        assertEquals(listOf("claim 0 true", "release 1", "restore 0", "restore 1", "close"), port.events.takeLast(5))
        assertTrue(port.reads.isEmpty())
    }

    @Test fun cleanupErrorsAreCollectedAndCloseIsNotRetried() {
        val port = FakePort { if (it == "release 0" || it == "restore 1") error("failed $it") }
        val report = runTest { port }
        assertEquals(cleanup, port.events.takeLast(5))
        assertEquals(1, port.events.count { it == "close" })
        assertTrue(report.contains("FAIL · 0/20") && report.contains("failed release 0") && report.contains("failed restore 1"))
    }

    @Test fun stalledEndpointPreservesFeatureUnitEvidenceButFailsTheCycle() {
        val port = FakePort { if (it == "read 1") error("stall") }
        val report = runTest { port }
        assertTrue(report.contains("FAIL · 0/20") && report.contains("stall"))
        assertTrue(report.contains("GET_MIN = -60.0 dB"))
        assertEquals(6, port.reads.size)
        assertEquals(cleanup, port.events.takeLast(5))
    }

    @Test fun lateVolumeFailureKeepsPreviousReadingsAndCleansUp() {
        val port = FakePort { if (it == "read 6") error("GET_RES stalled") }
        val report = runTest { port }
        assertTrue(report.contains("FAIL · 0/20") && report.contains("GET_RES stalled"))
        assertTrue(report.contains("Mute GET_CUR = false") && report.contains("GET_MAX = 0.0 dB"))
        assertEquals(cleanup, port.events.takeLast(5))
    }

    @Test fun rateOutsidePlaybackDescriptorCannotPass() {
        val error = assertThrows(IllegalStateException::class.java) {
            UsbControlQueries.uac1Rate(3, target.stream.formats) { byteArrayOf(0x44, 0xac.toByte(), 0) }
        }
        assertTrue(error.message!!.contains("44100 Hz"))
    }

    @Test fun leakedDeviceFdStopsImmediatelyAndMissingEvidenceCannotPass() {
        var opened = 0
        val leak = runTest(count = { UsbFdCount(70, opened) }) { opened++; FakePort() }
        assertEquals(1, opened)
        assertTrue(leak.contains("FAIL · 0/20") && leak.contains("possible leak"))
        val missing = runTest(count = { null }) { FakePort() }
        assertTrue(missing.contains("FAIL") && missing.contains("FD check unavailable"))
    }

    @Test fun cancellationDuringEndpointReadPropagatesAfterRelease() {
        val port = FakePort { if (it == "read 1") throw CancellationException("sheet dismissed") }
        assertThrows(CancellationException::class.java) { runTest { port } }
        assertEquals(1, port.reads.size)
        assertEquals(cleanup, port.events.takeLast(5))
    }

    @Test fun unrelatedClockCannotBeSelectedEvenWhenItIsTheOnlyClock() {
        val d = info.descriptors
        val ac = requireNotNull(d.control).copy(version = 0x0200, bcdADC = 0x0200, clockSources = listOf(17))
        fun clock(id: Int) = d.copy(control = ac.copy(terminals = ac.terminals.map {
            if (it.id == 1) it.copy(clockSourceId = id) else it
        }))
        for (id in listOf(0, 22)) {
            val report = runTest(info.copy(descriptors = clock(id))) { throw AssertionError("Opened unrelated clock") }
            assertTrue(report.contains("FAIL · 0/20") && report.contains("Clock Source"))
        }
        assertEquals(17, UsbProbeTarget.select(clock(17)).clock)
    }
}
