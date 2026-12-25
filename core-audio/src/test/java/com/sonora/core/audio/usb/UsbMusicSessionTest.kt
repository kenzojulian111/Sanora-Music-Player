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
    private val setup = listOf("IF 1 alt 1", "mute", "volume", "min", "max", "res", "mute 1", "mute",
        "volume -8960", "volume", "mute 0", "mute", "SET 3", "GET 3", "volume", "mute")
    private val cleanup = listOf("release 0", "release 1", "restore 0", "restore 1", "close")

    private class FakePort(private val onEvent: (String) -> Unit = {}) : UsbMusicPort {
        val events = mutableListOf<String>()
        val writes = mutableListOf<UsbMusicRateSet>()
        val closed = mutableListOf<Pair<String, Boolean>>()
        val log = StringBuilder()
        var bound = true
        var measured = UsbSpeed.FULL
        var written = 3
        var readback: ByteArray? = null
        var volume = byteArrayOf(0, 0)
        var mute: Byte = 0
        var min = -45 * 256
        var max = 0
        var resolution = 1
        var ignoreVolume = false
        var resetAfterRate = false
        var refuseVolume = false
        var shortVolume = false
        var detached = false
        override val fd = 85
        fun event(name: String) {
            events += name
            onEvent(name)
        }
        override fun verifyDevice() = event("verify")
        override fun hasAudioDriver(number: Int): Boolean {
            event("driver $number")
            return bound
        }
        override fun claim(number: Int, detachAudio: Boolean) {
            assertEquals(bound, detachAudio)
            event("claim $number")
        }
        override fun speed(): String = throw AssertionError("Expected measured bus speed")
        override fun measure(): UsbSpeedMeasurement {
            event("measure")
            return UsbSpeedMeasurement(measured, "synthetic")
        }
        override fun selectAlt(number: Int, alt: Int) = event("IF $number alt $alt")
        override fun writeRate(rate: UsbMusicRateSet): Int {
            if (resetAfterRate) volume = byteArrayOf(0, 0)
            writes += rate
            event("SET ${rate.index}")
            return written
        }
        fun raw(n: Int) = byteArrayOf(n.toByte(), (n shr 8).toByte())
        override fun writeFeature(data: UsbVolumeControls.Set): Int {
            assertEquals(0x21, data.type)
            assertEquals(1, data.request)
            assertEquals(0x0200, data.index)
            when (data.value) {
                0x0100 -> {
                    mute = data.payload.single()
                    event("mute $mute")
                }
                0x0200 -> {
                    assertEquals(2, data.payload.size)
                    event("volume " + ((data.payload[1].toInt() shl 8) or (data.payload[0].toInt() and 255)))
                    if (refuseVolume) return -1
                    if (!ignoreVolume) volume = data.payload.copyOf()
                }
                else -> throw AssertionError("Non-master or unexpected control")
            }
            return data.payload.size
        }
        override fun read(request: UsbControlRead): ByteArray {
            val ep = writes.singleOrNull()?.index ?: 0
            return when (request) {
                UsbControlRead(0xA2, 0x81, 0x0100, ep, 3) -> {
                    event("GET $ep")
                    readback ?: writes.single().payload.copyOf()
                }
                UsbControlRead(0xA1, 0x81, 0x0100, 0x0200, 1) -> byteArrayOf(mute).also { event("mute") }
                UsbControlRead(0xA1, 0x81, 0x0200, 0x0200, 2) ->
                    (if (shortVolume) byteArrayOf(0) else volume).also { event("volume") }
                UsbControlRead(0xA1, 0x82, 0x0200, 0x0200, 2) -> raw(min).also { event("min") }
                UsbControlRead(0xA1, 0x83, 0x0200, 0x0200, 2) -> raw(max).also { event("max") }
                UsbControlRead(0xA1, 0x84, 0x0200, 0x0200, 2) -> raw(resolution).also { event("res") }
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
        UsbMusicSession.open(device, selected, port.log, hardwareRequested = true,
            checkAttached = guard, detached = { port.detached }) {
            port.event("open")
            port
        }

    @Test fun repeatedAttachReleaseAndDetachLeaveNoDoubleCloseOrStaleControl() {
        repeat(120) { index ->
            val port = FakePort()
            val session = openDefault(port)
            port.detached = index % 2 == 0
            session.close()
            session.close()
            assertEquals(1, port.events.count { it == "close" })
            assertEquals(1, port.closed.size)
            assertEquals(!port.detached, "IF 1 alt 0" in port.events)
            val count = port.events.size
            assertThrows(IllegalStateException::class.java) { session.refreshVolume() }
            assertEquals(count, port.events.size)
            assertTrue(port.events.none { it == "claim 3" || it == "claim 2" })
        }
    }

    // Omit hardwareRequested intentionally. Production must be GET-only by default.
    private fun openDefault(port: FakePort) = UsbMusicSession.open(info, choice, port.log,
        checkAttached = {}, detached = { port.detached }) {
        port.event("open")
        port
    }

    @Test fun defaultSessionProbesButNeverWritesFeatureUnitEvenOnVolumeMuteRefreshAndClose() {
        val port = FakePort()
        openDefault(port).use { session ->
            val initial = session.volume
            assertTrue(!initial.hardwareRequested && !initial.hardwareVerified)
            assertEquals("SW only", initial.mode)
            assertEquals(-35.0, initial.softwareDb, 0.0)
            assertEquals(0.0, requireNotNull(initial.hardwareDb), 0.0)
            assertTrue(initial.report().contains("HW vol: read-only · opt-in OFF"))
            assertTrue(initial.report().contains("CUR 0.0 · MIN -45.0 · MAX 0.0 · RES 0.00390625 dB"))
            assertEquals(claims + listOf("IF 1 alt 1", "mute", "volume", "min", "max", "res",
                "SET 3", "GET 3", "volume", "mute"), port.events)
            assertEquals(-33.0, session.changeVolume(initial.step + 1).softwareDb, 0.0)
            port.volume = port.raw(-15 * 256)
            val knob = session.refreshVolume()
            assertEquals(-15.0, requireNotNull(knob.hardwareDb), 0.0)
            assertEquals(-33.0, knob.softwareDb, 0.0)
            assertEquals(initial.step + 1, knob.step)
            assertTrue(session.changeVolume(0).muted)
            port.volume = port.raw(0)
            assertTrue(session.refreshVolume().muted)
            assertEquals(-35.0, session.changeVolume(initial.step).softwareDb, 0.0)
        }
        assertTrue(port.events.none { it.startsWith("volume ") || it.startsWith("mute ") })
        assertEquals(listOf("IF 1 alt 0") + cleanup, port.events.takeLast(6))
    }

    @Test fun failedReadOnlyQueriesNeverGrantWriteAccessOrUnmuteSoftware() {
        val port = FakePort().apply { shortVolume = true }
        openDefault(port).use { session ->
            assertNull(session.volume.hardwareDb)
            assertEquals(-35.0, session.volume.softwareDb, 0.0)
            assertTrue(session.changeVolume(0).muted)
            port.shortVolume = false
            port.mute = 1
            val recovered = session.refreshVolume()
            assertTrue(recovered.muted && recovered.hardwareMuted == true && !recovered.hardwareVerified)
            assertEquals(0.0, requireNotNull(recovered.hardwareDb), 0.0)
            port.shortVolume = true
            val failed = session.refreshVolume()
            assertTrue(failed.muted && failed.step == 0)
            assertNull(failed.hardwareDb)
        }
        assertEquals(1, port.mute.toInt())
        assertTrue(port.events.none { it.startsWith("volume ") || it.startsWith("mute ") })
    }

    @Test fun eligibilityRequiresPlaybackMasterVolumeOnThisPermittedUac1Device() {
        val ac = requireNotNull(d.control)
        val mic = ac.featureUnits.single { it.id == 5 }
        val speaker = ac.featureUnits.single { it.id == 2 }
        assertTrue(info.supportsMasterVolume())
        assertTrue(!info.copy(hasPermission = false).supportsMasterVolume())
        assertTrue(!info.copy(productId = 1).supportsMasterVolume())
        assertTrue(!info.copy(descriptors = d.copy(control = ac.copy(version = 0x0200))).supportsMasterVolume())
        for (units in listOf(listOf(mic), listOf(speaker.copy(controls = listOf(1, 3, 3)), mic),
            listOf(speaker.copy(sourceId = 4), mic))) {
            val synthetic = info.copy(descriptors = d.copy(control = ac.copy(featureUnits = units)))
            assertTrue(!synthetic.supportsMasterVolume())
        }
    }

    @Test fun ab13xVerifiesSafeMasterBeforeEndpointRateAndKeepsHidAndMicUnclaimed() {
        val port = FakePort()
        val session = open(port)
        assertEquals(port.fd, session.fd)
        assertTrue(session.volume.hardwareRequested && session.volume.hardwareVerified)
        assertEquals(claims + setup, port.events)
        with(port.writes.single()) {
            assertEquals(0x22, type)
            assertEquals(0x01, request)
            assertEquals(0x0100, value)
            assertEquals(0x03, index)
            assertArrayEquals(byteArrayOf(-128, -69, 0), payload)
        }
        assertTrue(port.log.contains("GET_CUR = 48000 Hz [80 BB 00]"))
        assertTrue(port.log.contains("HW -35.0 dB · SW 0.0 dB"))
        assertEquals(listOf("claim 1", "claim 0"), port.events.filter { it.startsWith("claim") })
        assertTrue(d.interfaces.any { it.number == 3 && it.interfaceClass == 3 })
        assertTrue(session.volume.report().contains("FU 2 master CN=0x00 · IF 0 · Mute=false"))
        assertTrue(session.volume.report().contains("CUR -35.0 · MIN -45.0 · MAX 0.0 · RES 0.00390625 dB"))
        session.closeReason = "track ended"
        session.close()
        session.close()
        assertEquals(listOf("track ended" to false), port.closed)
        assertEquals(claims + setup + "IF 1 alt 0" + cleanup, port.events)
        assertTrue(port.log.contains("Released IF 0/1 · USB cleanup complete · FD closed"))
        assertThrows(IllegalStateException::class.java) { session.fd }
        assertThrows(IllegalStateException::class.java) { session.changeVolume(32) }
        assertThrows(IllegalStateException::class.java) { session.refreshVolume() }
        assertArrayEquals(port.raw(-35 * 256), port.volume)
    }

    @Test fun previouslyUnboundAudioInterfacesAreReprobedForAndroidOnRelease() {
        val port = FakePort().apply { bound = false }
        open(port).use { assertTrue(port.log.contains("Claim IF 1 · driver=unbound")) }
        assertEquals(claims + setup + "IF 1 alt 0" + cleanup, port.events)
    }

    @Test fun hardwareOrHybridStepsApplyAttenuationExactlyOnceAndReleaseNeverWritesUnity() {
        val port = FakePort()
        open(port).use { session ->
            for (step in 1..UsbVolumeState.MAX_STEP) {
                val volume = session.changeVolume(step)
                val desired = UsbVolumeState.dbForStep(step)
                assertEquals(step, volume.step)
                assertTrue(volume.hardwareVerified && !volume.muted)
                assertEquals(maxOf(desired, -45).toDouble(), requireNotNull(volume.hardwareDb), 0.0)
                assertEquals(minOf(0, desired + 45).toDouble(), volume.softwareDb, 0.0)
                assertEquals(desired.toDouble(), volume.hardwareDb + volume.softwareDb, 0.0)
                assertEquals(if (desired < -45) "Hybrid" else "HW FU2 + SW unity", volume.mode)
            }
            val mute = session.changeVolume(0)
            assertTrue(mute.muted && mute.hardwareMuted == true)
            assertArrayEquals(port.raw(-45 * 256), port.volume)
            assertEquals(1, port.mute.toInt())
            val resumed = session.changeVolume(UsbVolumeState.START_STEP)
            assertTrue(!resumed.muted && resumed.hardwareMuted == false)
            assertEquals(0, port.mute.toInt())
            port.events.clear()
        }
        assertEquals(listOf("IF 1 alt 0") + cleanup, port.events)
        assertArrayEquals(port.raw(-35 * 256), port.volume)
    }

    @Test fun externalKnobRefreshIsReadOnlyAndStepsAreRelativeToTheLatestHardwareValue() {
        val port = FakePort()
        open(port).use { session ->
            port.events.clear()
            port.volume = port.raw(-39 * 256)
            val synced = session.refreshVolume()
            assertEquals(-39.0, synced.hardwareDb!!, 0.0)
            assertEquals(12, synced.step)
            assertEquals(listOf("volume", "mute"), port.events)
            port.volume = port.raw(-43 * 256) // knob moved again while the key was in flight
            val up = session.changeVolume(synced.step + 1)
            assertEquals(11, up.step)
            assertEquals(-41.0, up.hardwareDb!!, 0.0)
            port.mute = 1
            assertTrue(session.refreshVolume().muted)
            port.mute = 0
            assertEquals(11, session.refreshVolume().step)
            assertTrue("volume 0" !in port.events)
        }
    }

    @Test fun coarseHardwareResolutionFallsBackBeforeFirstWriteIncludingMute() {
        for (res in listOf(513, 80 * 256)) {
            val port = FakePort().apply { min = -80 * 256; resolution = res }
            open(port).use { session ->
                assertTrue(!session.volume.hardwareVerified)
                assertEquals(-35.0, session.volume.softwareDb, 0.0)
                assertTrue(session.volume.report().contains("RES exceeds 2 dB"))
                assertTrue(session.changeVolume(0).muted)
                assertEquals(-35.0, session.changeVolume(UsbVolumeState.START_STEP).softwareDb, 0.0)
            }
            assertTrue(port.events.none { it.startsWith("volume ") || it.startsWith("mute ") })
        }
        open(FakePort().apply { resolution = 512 }).use { assertTrue(it.volume.hardwareVerified) }
    }

    @Test fun unexpectedUnityReadbackCannotBecomeTheNextKeysStartingLevel() {
        for (raw in listOf(0, -1, -256, -300, -12 * 256)) {
            val port = FakePort()
            open(port).use { session ->
                port.events.clear()
                port.volume = port.raw(raw)
                val reset = session.refreshVolume()
                assertTrue(!reset.hardwareVerified && !reset.muted)
                assertEquals(raw / 256.0, requireNotNull(reset.hardwareDb), 0.0)
                assertEquals(-35.0, reset.softwareDb, 0.0)
                val up = session.changeVolume(reset.step + 1)
                assertEquals(-33.0, up.softwareDb, 0.0)
                assertEquals(listOf("volume", "mute"), port.events)
            }
        }
    }

    @Test fun externalUnmuteAtUnityStaysDigitallySilentUntilAnExplicitSafeCommand() {
        val port = FakePort()
        open(port).use { session ->
            session.changeVolume(UsbVolumeState.MAX_STEP)
            port.mute = 1
            assertTrue(session.refreshVolume().muted)
            port.events.clear()
            port.mute = 0
            val reset = session.refreshVolume()
            assertTrue(reset.muted && !reset.hardwareVerified && reset.hardwareMuted == false)
            assertEquals(0, reset.step)
            assertEquals(-60.0, session.changeVolume(reset.step + 1).softwareDb, 0.0)
            assertEquals(listOf("volume", "mute"), port.events)
        }
    }

    @Test fun unityResetDuringRelativeCommandAndFailedWritesCannotIncreaseQuietTrim() {
        for (reset in listOf(true, false)) {
            val port = FakePort()
            open(port).use { session ->
                val quiet = session.changeVolume(9) // -45 dB
                port.events.clear()
                if (reset) port.volume = port.raw(0) else port.refuseVolume = true
                val safe = session.changeVolume(quiet.step + 1)
                assertTrue(!safe.hardwareVerified)
                assertEquals(-45.0, safe.softwareDb, 0.0)
                assertEquals(quiet.step, safe.step)
                assertTrue("volume 0" !in port.events)
            }
        }
    }

    @Test fun failedOrAmbiguousControlsAndInvalidRangesCannotOpenAtUnity() {
        for (port in listOf(FakePort().apply { refuseVolume = true }, FakePort().apply { ignoreVolume = true },
            FakePort().apply { shortVolume = true }, FakePort().apply { resolution = 0 },
            FakePort().apply { min = 0 }, FakePort().apply { min = 1 },
            FakePort().apply { resetAfterRate = true }, FakePort { if (it == "min") error("stalled") })) {
            open(port).use { session ->
                assertEquals(-35.0, session.volume.softwareDb, 0.0)
                assertTrue(!session.volume.hardwareVerified)
                assertTrue(session.volume.report().contains("HW vol: unavailable · SW fallback"))
                assertEquals(0, port.mute.toInt())
                assertEquals(-45.0, session.changeVolume(9).softwareDb, 0.0)
            }
            assertTrue("volume 0" !in port.events)
        }
    }

    @Test fun lossOfVerificationDuringMuteStaysSilentEvenIfAnUpwardEventArrives() {
        val port = FakePort()
        open(port).use { session ->
            session.changeVolume(0)
            port.shortVolume = true
            val failure = session.changeVolume(UsbVolumeState.MAX_STEP)
            assertTrue(failure.muted && !failure.hardwareVerified && failure.softwareDb <= -35.0)
            assertEquals(1, port.mute.toInt())
            assertTrue("volume 0" !in port.events)
        }
    }

    @Test fun failedPreflightReadOnMuteStillMutesSoftwareWithoutAnyWrite() {
        val port = FakePort()
        open(port).use { session ->
            port.shortVolume = true
            port.events.clear()
            val result = session.changeVolume(0)
            assertTrue(result.muted && !result.hardwareVerified)
            assertEquals(0, result.step)
            assertTrue(port.events.all { it == "volume" || it == "mute" })
        }
    }

    @Test fun cancellingDuringStartupRangeQueryPreventsSubsequentMuteOrVolumeWrites() {
        val port = FakePort()
        assertThrows(CancellationException::class.java) {
            open(port) { if (port.events.lastOrNull() == "res") throw CancellationException("Stop") }
        }
        assertEquals(claims + setup.takeWhile { it != "mute 1" } + "IF 1 alt 0" + cleanup, port.events)
    }

    @Test fun endControlsDuringReadPreventsAllFurtherTransfersAndStillReleasesOnce() {
        lateinit var session: UsbMusicSession
        var stop = false
        val port = FakePort { if (stop && it == "volume") session.endControls() }
        session = open(port)
        port.events.clear()
        stop = true
        assertThrows(CancellationException::class.java) { session.changeVolume(UsbVolumeState.MAX_STEP) }
        assertThrows(CancellationException::class.java) { session.refreshVolume() }
        session.close()
        session.close()
        assertEquals(listOf("volume", "IF 1 alt 0") + cleanup, port.events)
        assertArrayEquals(port.raw(-35 * 256), port.volume)
    }

    @Test fun safeStartClampsAtBothEndsOfARealHardwareRange() {
        val highMin = FakePort().apply { min = -30 * 256 }
        open(highMin).use {
            assertEquals(-30.0, it.volume.hardwareDb!!, 0.0)
            assertEquals(-5.0, it.volume.softwareDb, 0.0)
        }
        val lowMax = FakePort().apply { max = -40 * 256; volume = raw(max) }
        open(lowMax).use {
            assertEquals(-40.0, it.volume.hardwareDb!!, 0.0)
            assertEquals(0.0, it.volume.softwareDb, 0.0)
        }
    }

    @Test fun playAfterTimeoutReopensSameAttachmentWithCleanControlsAndSafeGain() {
        val device = info.copy(attachmentId = 41L, read = UsbDescriptorRead.Ready(ab13xDescriptors()))
        val source = SourceStreamInfo(48_000, 24, 2, mimeType = "audio/flac")
        for (stage in listOf(2, 3)) { // No progress during playback vs timed out during stop drain.
            val previous = DirectUsbStatus(busy = true, active = true, sessionId = 7L,
                volume = UsbVolumeState(step = 24, softwareDb = -15.0))
            val old = FakePort()
            val failure = open(old, device).use { usbMusicFailure(-110, stage) }
            assertEquals(claims + setup + "IF 1 alt 0" + cleanup, old.events)
            val policy = UsbRoutePolicy().afterClose(device.attachmentId, failure, 600)
            assertNull(policy.reconnectMessage)
            assertEquals(if (stage == 3) 0 else 1, policy.consecutiveFailures)

            val retry = requireNotNull(policy.select(listOf(device), source))
            assertSame(device, retry.device)
            val opening = previous.opening(device.attachmentId)
            assertEquals(device.attachmentId, opening.attachmentId)
            assertEquals(8L, opening.sessionId)
            assertEquals(-35.0, opening.volume.softwareDb, 0.0)
            assertEquals(UsbVolumeState.START_STEP, opening.volume.step)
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
        for (step in listOf("IF 1 alt 1", "SET 3", "GET 3")) {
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
        assertEquals(claims + setup.takeWhile { it != "GET 3" } + cleanup, gone.events)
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
        assertEquals(claims + setup.dropLast(2) + "IF 1 alt 0" + cleanup, port.events)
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
        open(port, synthetic, desired).use {
            assertEquals("SW fallback", it.volume.mode)
            assertEquals(-35.0, it.volume.softwareDb, 0.0)
            assertTrue(it.changeVolume(0).muted)
            assertEquals(-45.0, it.changeVolume(9).softwareDb, 0.0)
        }
        assertTrue(port.log.contains("Released IF 1 · USB cleanup complete · FD closed"))
        assertArrayEquals(byteArrayOf(0, 0x77, 1), port.writes.single().payload)
        assertEquals(listOf("open", "verify", "driver 1", "claim 1", "measure", "IF 1 alt 2", "SET 4", "GET 4",
            "IF 1 alt 0", "release 1", "restore 1", "close"), port.events)
        val wrong = FakePort().apply { readback = byteArrayOf(0x44, 0xAC.toByte(), 0) }
        assertThrows(IllegalStateException::class.java) { open(wrong, synthetic, desired) }
        assertEquals(port.events, wrong.events)
    }
}
