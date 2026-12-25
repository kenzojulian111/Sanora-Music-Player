package com.sonora.core.audio.usb

import com.sonora.core.audio.SourceStreamInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class DirectUsbRuntimeTest {
    private val raw = ab13xDescriptors()
    private val descriptors = UsbAudioDescriptorParser.parse(raw)
    private val dac = UsbAudioDeviceInfo(
        7, 0x001F, 0x0B21, null, null, null, true, descriptors, UsbSpeed.FULL,
        attachmentId = 41L, read = UsbDescriptorRead.Ready(raw),
    )
    private val source = SourceStreamInfo(48_000, 16, 2, mimeType = "audio/flac")
    private val policy = UsbRoutePolicy()

    @Test fun permissionUsesOneShotMutableCallbackOnlyOnModernAndroid() {
        val once = android.app.PendingIntent.FLAG_ONE_SHOT
        assertEquals(once, usbPermissionFlags(30))
        for (sdk in 31..36) assertEquals(once or android.app.PendingIntent.FLAG_MUTABLE, usbPermissionFlags(sdk))
    }

    @Test fun relativeKeysAndMuteNeverRestoreAStaleHighLevel() {
        val hw = UsbVolumeState(hardwareVerified = true, hardwareDb = -35.0, softwareDb = 0.0)
        assertEquals(0, hw.trim())
        assertEquals(15, hw.target(VolumeCommand.Relative(32), 32))
        assertEquals(13, hw.target(VolumeCommand.Relative(-32), 32))
        assertEquals(0, hw.target(VolumeCommand.Mute(null), 32))
        assertTrue(hw.needsFade(0))
        assertTrue(hw.needsFade(31))
        assertTrue(hw.needsFade(15))
        assertFalse(hw.needsFade(hw.step))
        assertFalse(UsbVolumeState().needsFade(15))
        val muted = hw.copy(muted = true, step = 0)
        assertEquals(-1000, muted.trim())
        assertEquals(14, muted.target(VolumeCommand.Mute(false), 32))
        assertEquals(5, muted.target(VolumeCommand.Mute(null), 5))
        assertNull(hw.target(VolumeCommand.Refresh, 32))
        assertEquals(-35, UsbVolumeState().trim())
    }

    @Test fun pendingVolumeIncreasesAreBoundedAndCannotBuryMuteOrOutliveVerification() {
        val requests = VolumeRequests()
        val up = VolumeCommand.Relative(1)
        val down = VolumeCommand.Relative(-1)
        repeat(40) { requests.offer(up) }
        assertEquals(up, requests.poll())
        assertEquals(up, requests.poll())
        assertNull(requests.poll())
        requests.offer(up)
        requests.offer(down)
        assertEquals(down, requests.poll())
        assertNull(requests.poll())
        requests.offer(up)
        requests.failedVerification()
        assertNull(requests.poll())
        requests.offer(up)
        requests.offer(VolumeCommand.Mute(null))
        requests.offer(VolumeCommand.Absolute(32))
        requests.offer(VolumeCommand.Refresh)
        assertTrue(requests.mutePending())
        requests.failedVerification()
        assertEquals(VolumeCommand.Mute(true), requests.poll())
        assertNull(requests.poll())
    }

    @Test fun detachDuringToggleCannotLeaveAStandbySwitchWaitingForAnUnchangedTarget() {
        val pending = DirectUsbStatus(switching = true)
        assertFalse(pending.afterDeviceRefresh(emptyList()).switching)
        assertTrue(pending.afterDeviceRefresh(listOf(dac)).switching)
        assertTrue(pending.copy(busy = true).afterDeviceRefresh(emptyList()).switching)
    }

    @Test fun hardwareConsentIsNeverInferredFromPermissionOrCarriedToAnotherAttachment() {
        val initial = DirectUsbStatus().withHardwareDevice(dac)
        assertTrue(initial.hardwareAvailable)
        assertFalse(initial.hardwareRequested)
        val allowed = initial.copy(hardwareAttachment = dac.attachmentId)
        assertTrue(allowed.withHardwareDevice(dac).opening(dac.attachmentId).hardwareRequested)
        assertFalse(allowed.withHardwareDevice(dac.copy(attachmentId = 42L)).hardwareRequested)
        assertFalse(allowed.withHardwareDevice(dac.copy(hasPermission = false)).hardwareRequested)
        assertFalse(allowed.withHardwareDevice(null).withHardwareDevice(dac).hardwareRequested)
        assertFalse(allowed.opening(42L).hardwareRequested)
    }

    @Test fun cableLayoutCannotBeInferredFromAVidPidOrAStaleGrant() {
        assertTrue(dac.hasAb13xCableRemote)
        assertFalse(dac.copy(hasPermission = false).hasAb13xCableRemote)
        val otherRevision = raw.copyOf().apply { this[12] = 1 }
        assertFalse(dac.copy(read = UsbDescriptorRead.Ready(otherRevision)).hasAb13xCableRemote)
        assertFalse(dac.copy(read = UsbDescriptorRead.Ready(raw.copyOf(211))).hasAb13xCableRemote)
    }

    @Test fun successfulProgressIsRequiredAndReportedDescriptorsExcludeSerial() {
        assertFalse(isoProgress(0, 0))
        assertFalse(isoProgress(16, 0))
        assertFalse(isoProgress(0, 1))
        assertTrue(isoProgress(16, 1))
        val stream = descriptors.playbackStreams.single()
        val description = dac.describeOutput(stream)
        assertEquals(description, dac.copy(serial = "secret").describeOutput(stream))
        assertTrue(description.contains("001F:0B21 · bcdDevice=0x0100 · UAC1"))
        assertTrue(description.contains("IF 1 alt=1 · EP 0x03 · Adaptive"))
        assertTrue(description.contains("descriptors SHA256/64="))
    }

    @Test fun earlyUsbfsFailureDoesNotImpersonatePhysicalDetachOrAReplug() {
        val faulted = policy.afterClose(41, UsbTransportFailure.native(19), 1)
        assertEquals(41L, faulted.routeId(listOf(dac)))
        assertEquals(-41L, faulted.routeId(listOf(dac.copy(hasPermission = false))))
        assertNull(faulted.routeId(emptyList()))
        assertEquals(42L, faulted.routeId(listOf(dac.copy(attachmentId = 42L))))
    }

    @Test fun defaultPolicySelectsOnlyOnePermittedPlaybackDevice() {
        val second = dac.copy(deviceId = 8, attachmentId = 42L)
        val mic = second.copy(descriptors = descriptors.copy(streams = descriptors.captureStreams))
        assertNull(policy.target(emptyList()))
        assertNull(policy.target(listOf(mic)))
        assertSame(dac, policy.target(listOf(mic, dac)))
        assertSame(dac, policy.target(listOf(dac, second.copy(hasPermission = false))))
        assertNull(policy.target(listOf(dac, second)))
        assertNull(policy.target(listOf(second, dac)))
    }

    @Test fun cachedDescriptorsCannotBypassPermissionOrAnIncompleteProbe() {
        val pending = listOf(
            UsbDescriptorRead.Idle, UsbDescriptorRead.WaitingForPermission, UsbDescriptorRead.Denied,
            UsbDescriptorRead.Reading, UsbDescriptorRead.Failed, UsbDescriptorRead.Empty, UsbDescriptorRead.Ready(byteArrayOf()),
        )
        for (device in pending.map { dac.copy(read = it) } + dac.copy(hasPermission = false)) {
            assertNull(policy.target(listOf(device)))
            assertNull(policy.plan(device, source))
        }
    }

    @Test fun aFailedAttachmentRemainsBlockedUntilReplugEvenIfTheDeviceIdIsReused() {
        val failed = policy.copy(failed = dac.attachmentId)
        val refreshed = dac.copy(read = UsbDescriptorRead.Ready(raw.copyOf()))
        assertNull(failed.target(listOf(refreshed)))
        assertNull(failed.plan(refreshed, source))
        assertEquals(policy.routeId(listOf(dac)), failed.routeId(listOf(refreshed)))
        assertThrows(UsbOutputBlocked::class.java) { failed.select(listOf(refreshed), source) }
        val replugged = refreshed.copy(attachmentId = 42L)
        assertSame(replugged, failed.target(listOf(replugged)))
        assertEquals(48_000, failed.plan(replugged, source)?.rateHz)
        assertNull(failed.plan(replugged.copy(hasPermission = false), source))
    }

    @Test fun timeoutAllowsTwoExplicitReopensWithoutReroutingOrBypassingPermission() {
        val fault = requireNotNull(usbMusicFailure(-110, stage = 2))
        assertEquals("USB timeout (errno=110) · Press Play to retry", fault.message(false))
        val first = policy.afterClose(41, fault, 80_000)
        val second = first.afterClose(41, fault, 100)
        for (retry in listOf(first, second)) {
            assertNull(retry.failed)
            assertEquals(policy.routeId(listOf(dac)), retry.routeId(listOf(dac)))
            assertSame(dac, retry.select(listOf(dac), source)?.device)
            assertEquals(48_000, retry.select(listOf(dac), source)?.choice?.rateHz)
            val denied = dac.copy(hasPermission = false)
            assertThrows(UsbOutputBlocked::class.java) { retry.select(listOf(denied), source) }
            assertTrue(retry.requiresDirect(listOf(denied)))
        }
        val third = second.afterClose(41, fault, 0)
        val blocked = assertThrows(UsbOutputBlocked::class.java) { third.select(listOf(dac), source) }
        assertEquals("USB timeout (errno=110) · Reconnect DAC", blocked.message)
        assertEquals(policy.routeId(listOf(dac)), third.routeId(listOf(dac)))
        assertTrue(third.requiresDirect(listOf(dac)))
        assertEquals(1, second.afterClose(41, fault, 10_000).consecutiveFailures)
        assertEquals(1, third.afterClose(42, fault, 0).consecutiveFailures)
        assertEquals(policy, second.afterClose(41, null, 0))
    }

    @Test fun onlyStopDrainTimeoutCanSuppressAnActualTimeoutFailure() {
        assertNull(usbMusicFailure(0, stage = 0))
        assertNull(usbMusicFailure(-110, stage = 3))
        for (errno in listOf(19, 108)) {
            val removal = requireNotNull(usbMusicFailure(-errno, stage = 3))
            assertTrue(removal.needsReconnect)
            assertEquals(dac.attachmentId, policy.afterClose(dac.attachmentId, removal, 0).failed)
        }
        for (stage in listOf(1, 2, 4, 5, 6, 8, 9)) {
            assertEquals(UsbTransportFailure.native(110), usbMusicFailure(-110, stage))
        }
    }

    @Test fun disconnectAndFailedOpenRequireNewAttachmentButProtocolErrorCanBeRetried() {
        for (failure in listOf(UsbTransportFailure.native(19), UsbTransportFailure.native(108), UsbTransportFailure.open)) {
            val closed = policy.afterClose(41, failure, 0)
            assertEquals(41L, closed.failed)
            assertNull(closed.target(listOf(dac)))
            val next = dac.copy(attachmentId = 42L)
            assertSame(next, closed.target(listOf(next)))
            assertTrue(closed.reconnectMessage!!.endsWith("Reconnect DAC"))
        }
        assertNull(policy.afterClose(41, UsbTransportFailure.native(71), 0).failed)
    }

    @Test fun foregroundChangesAreDiagnosticOnlyAndDoNotChangeTheSession() {
        val initial = DirectUsbRuntime.status.value
        repeat(2) { DirectUsbRuntime.activityVisibility(true) }
        DirectUsbRuntime.activityVisibility(false)
        assertTrue(DirectUsbRuntime.isForeground)
        DirectUsbRuntime.activityVisibility(false)
        assertFalse(DirectUsbRuntime.isForeground)
        assertSame(initial, DirectUsbRuntime.status.value)
    }

    @Test fun lateSuccessAndNoProgressHaveDistinctDiagnosticsEvenAtTheSameErrno() {
        val stats = IntArray(16)
        stats[11] = 1
        stats[12] = 155
        stats[13] = 1
        assertTrue(usbTransferDiagnostic(stats, false).contains("stage=late-completion errno=0 elapsedSinceLastCompleteMs=155 isForeground=false recoveries=1"))
        stats[11] = 2
        stats[12] = 300
        stats[14] = 110
        assertTrue(usbTransferDiagnostic(stats, true).contains("stage=no-progress errno=110 elapsedSinceLastCompleteMs=300 isForeground=true"))
        stats[11] = 5
        assertTrue(usbTransferDiagnostic(stats, true).contains("stage=reap errno=110"))
    }

    @Test fun killSwitchBlocksSelectionAndPlanningUntilEnabledAgain() {
        val disabled = policy.copy(enabled = false)
        assertNull(disabled.target(listOf(dac)))
        assertNull(disabled.plan(dac, source))
        val initial = DirectUsbRuntime.status.value
        try {
            DirectUsbRuntime.setEnabled(false)
            assertFalse(DirectUsbRuntime.status.value.enabled)
            assertNull(DirectUsbRuntime.plan(dac, source))
            DirectUsbRuntime.setEnabled(true)
            assertEquals(48_000, DirectUsbRuntime.plan(dac, source)?.rateHz)
        } finally {
            DirectUsbRuntime.setEnabled(initial.enabled)
        }
    }

    @Test fun freshSessionsUseSafeGainAndStaleCallbacksCannotActivateAnIdleSink() {
        val fresh = DirectUsbStatus()
        assertTrue(fresh.enabled)
        assertFalse(fresh.active)
        assertFalse(fresh.busy)
        assertEquals(-35.0, fresh.volume.softwareDb, 0.0)
        assertEquals(-35.0, DirectUsbStatus(sessionId = 2L, busy = true).volume.softwareDb, 0.0)
        val idle = DirectUsbRuntime.status.value
        assertFalse(idle.busy)
        DirectUsbRuntime.setVolume(UsbVolumeState.MAX_STEP)
        DirectUsbRuntime.adjustVolume(1)
        DirectUsbRuntime.update(idle.sessionId, "stale stream", transfersConfirmed = true)
        DirectUsbRuntime.finish(idle.sessionId, "stale failure", UsbTransportFailure.native(110))
        assertEquals(idle, DirectUsbRuntime.status.value)
    }

    @Test fun ab13xBlocksBothDirectionsOfRateConversionWithoutPoisoningTheNextTrack() {
        for (hz in listOf(8000, 32_000, 44_100, 88_200, 96_000, 176_400, 192_000)) {
            val input = source.copy(sampleRate = hz)
            assertNull(policy.plan(dac, input))
            val refusal = assertThrows(UsbOutputBlocked::class.java) { policy.select(listOf(dac), input) }
            assertTrue(refusal.message!!.contains("$hz Hz"))
            assertTrue(refusal.message!!.contains("DAC supports 48000 Hz"))
            assertTrue(refusal.message!!.contains("SRC OFF"))
        }
        assertEquals(48_000, policy.select(listOf(dac), source)?.choice?.rateHz)
    }

    @Test fun attachedOutputReservesTheRouteBeforePermissionAndAfterErrorsButNotForMicOnly() {
        val pending = dac.copy(hasStreamingOut = true, hasPermission = false,
            read = UsbDescriptorRead.Idle, descriptors = UsbAudioDescriptorSet())
        val capture = dac.copy(descriptors = descriptors.copy(streams = descriptors.captureStreams))
        assertNull(policy.select(emptyList(), source))
        assertNull(policy.select(listOf(capture), source))
        assertNull(policy.copy(enabled = false).select(listOf(dac), source))
        assertNull(policy.copy(enabled = false).routeId(listOf(dac)))
        assertEquals(-41L, policy.routeId(listOf(pending)))
        assertEquals(41L, policy.routeId(listOf(dac)))
        for (device in listOf(pending, pending.copy(read = UsbDescriptorRead.Denied),
            pending.copy(hasPermission = true, read = UsbDescriptorRead.Reading),
            pending.copy(hasPermission = true, read = UsbDescriptorRead.Failed),
            dac.copy(speed = UsbSpeed.UNKNOWN))) {
            assertTrue(policy.requiresDirect(listOf(device)))
            assertThrows(UsbOutputBlocked::class.java) { policy.select(listOf(device), source) }
        }
        assertThrows(UsbOutputBlocked::class.java) { policy.select(listOf(dac, dac.copy(attachmentId = 42L)), source) }
    }

    @Test fun ab13xPlansStereoS16OnlyAt48k() {
        for (input in listOf(source, source.copy(bitsPerSample = 24), source.copy(channels = 1))) {
            val selected = requireNotNull(policy.plan(dac, input))
            assertEquals(48_000, selected.rateHz)
            assertEquals(UsbPcmFormat.S16LE, UsbPcmFormat.from(selected.format))
            assertEquals(2, selected.format.channels)
            assertEquals(1, selected.stream.interfaceNumber)
            assertEquals(1, selected.stream.altSetting)
            assertEquals(0x03, selected.stream.endpointAddress)
        }
    }

    // Keep the raw and parsed snapshots consistent. The alternate PID denotes a synthetic UAC1 DAC.
    private fun synthetic(speed: UsbSpeed = UsbSpeed.FULL, adjust: ByteArray.() -> Unit): UsbAudioDeviceInfo {
        val bytes = raw.copyOf().apply {
            this[10] = 9
            this[11] = 0
            adjust()
        }
        return dac.copy(productId = 9, speed = speed, descriptors = UsbAudioDescriptorParser.parse(bytes),
            read = UsbDescriptorRead.Ready(bytes))
    }

    @Test fun anotherDacCanSelectNativePacked24At96kButCannotInventAFallbackRate() {
        val packed = synthetic {
            // Type I 3-byte slot, 24 valid bits, one discrete rate 0x017700. Max packet 576 B.
            byteArrayOf(3, 24, 1, 0, 0x77, 1).copyInto(this, 0x89)
            byteArrayOf(0x40, 2).copyInto(this, 0x93)
        }
        val choice = requireNotNull(policy.plan(packed, source.copy(96_000, 24)))
        assertEquals(96_000, choice.rateHz)
        assertEquals(UsbPcmFormat.S24_3LE, UsbPcmFormat.from(choice.format))
        assertNull(policy.plan(packed, source.copy(sampleRate = 44_100)))
        assertNull(policy.plan(packed, source))
    }

    @Test fun onlySupportedHostCadencesAreEligibleForStreaming() {
        assertNull(policy.plan(dac.copy(speed = UsbSpeed.UNKNOWN), source))
        assertNull(policy.plan(dac.copy(speed = UsbSpeed.LOW), source))
        assertNull(policy.target(listOf(dac.copy(speed = UsbSpeed.HIGH))))
        assertNull(policy.plan(synthetic { this[0x95] = 2 }, source))
        val high = synthetic(UsbSpeed.HIGH) { this[0x95] = 4 }
        assertEquals(4, policy.plan(high, source)?.stream?.interval)
        assertNull(policy.plan(synthetic(UsbSpeed.HIGH) { this[0x95] = 5 }, source))
    }

    @Test fun unsupportedDecoderInputsCannotOpenAUsbStream() {
        for (rate in listOf(0, 7_999, 192_001, 384_000)) assertNull(policy.plan(dac, source.copy(sampleRate = rate)))
        for (channels in listOf(0, 3, 6)) assertNull(policy.plan(dac, source.copy(channels = channels)))
    }
}
