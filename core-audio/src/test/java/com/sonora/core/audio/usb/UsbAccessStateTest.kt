package com.sonora.core.audio.usb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbAccessStateTest {
    private val raw = ab13xDescriptors()
    private val pending = UsbAudioDeviceInfo(
        7, 0x001F, 0x0B21, "Generic", "AB13X", null, false, UsbAudioDescriptorSet(),
        attachmentId = 41L, hasStreamingOut = true,
    )
    private val dac = pending.copy(hasPermission = true, descriptors = UsbAudioDescriptorParser.parse(raw),
        speed = UsbSpeed.FULL, read = UsbDescriptorRead.Ready(raw))
    private val idle = DirectUsbStatus()
    private val streaming = idle.copy(busy = true, active = true, attachmentId = dac.attachmentId)

    private fun access(device: UsbAudioDeviceInfo, status: DirectUsbStatus = idle) =
        usbAccessState(listOf(device), status)

    @Test fun explicitGrantMayBeDeniedAndRetriedWithoutLosingDeviceIdentity() {
        assertSame(UsbAccessState.NoDevice, usbAccessState(emptyList(), idle))
        assertSame(UsbAccessState.NoDevice, access(pending.copy(hasStreamingOut = false)))
        val asking = pending.copy(read = UsbDescriptorRead.WaitingForPermission)
        val rejected = pending.copy(read = UsbDescriptorRead.Denied)
        for (enabled in listOf(true, false)) {
            val status = idle.copy(enabled = enabled)
            val required = access(pending, status)
            assertTrue(required is UsbAccessState.PermissionRequired && required.canRetry)
            assertEquals("AB13X", required.deviceLabel)
            assertEquals("001F:0B21", required.vidPid)
            assertTrue(access(asking, status) is UsbAccessState.Switching)
            val denied = access(rejected, status)
            assertTrue(denied is UsbAccessState.PermissionDenied && denied.canRetry)
            assertEquals(required.vidPid, denied.vidPid)
            assertTrue(access(rejected, status) is UsbAccessState.PermissionDenied)
            assertTrue(access(asking, status) is UsbAccessState.Switching)
            assertTrue(access(dac.copy(read = UsbDescriptorRead.Reading), status) is UsbAccessState.Switching)
            assertTrue(access(dac, status) is UsbAccessState.GrantedStandby)
        }
    }

    @Test fun canSwitchInStandbyOrPlaybackButRejectsDoubleTapDuringHandover() {
        assertTrue(idle.enabled)
        assertFalse(idle.canSwitch(true))
        assertTrue(idle.canSwitch(false))
        val opening = idle.opening(dac.attachmentId)
        assertTrue(access(dac, opening) is UsbAccessState.Switching)
        assertFalse(opening.canSwitch(false))
        assertTrue(access(dac, streaming) is UsbAccessState.Active)
        assertTrue(streaming.canSwitch(false))
        val draining = streaming.copy(enabled = false, active = false, switching = true)
        val off = idle.copy(enabled = false)
        for (state in listOf(draining, off.copy(switching = true), idle.copy(switching = true))) {
            assertFalse(state.canSwitch(false))
            assertFalse(state.canSwitch(true))
            assertTrue(access(dac, state) is UsbAccessState.Switching)
        }
        assertFalse(draining.copy(switching = false).canSwitch(true))
        assertTrue(off.canSwitch(true))
        assertFalse(off.canSwitch(false))
        assertTrue(access(dac, off) is UsbAccessState.GrantedStandby)
    }

    @Test fun secondaryDeviceCannotTakeTheActiveOwnersStatusEvenWhenListedFirst() {
        val other = dac.copy(deviceId = 8, attachmentId = 42L, product = "Other", vendorId = 9)
        for (devices in listOf(listOf(other, dac), listOf(dac, other))) {
            val active = usbAccessState(devices, streaming)
            assertTrue(active is UsbAccessState.Active)
            assertEquals("AB13X", active.deviceLabel)
            assertEquals("001F:0B21", active.vidPid)
            val ambiguous = usbAccessState(devices, idle) as UsbAccessState.Error
            assertEquals("multiple", ambiguous.code)
            assertFalse(ambiguous.canRetry)
        }
        val denied = other.copy(hasPermission = false, read = UsbDescriptorRead.Denied)
        val singleGrant = usbAccessState(listOf(denied, dac), idle)
        assertTrue(singleGrant is UsbAccessState.GrantedStandby)
        assertEquals("AB13X", singleGrant.deviceLabel)
    }

    @Test fun detachAndReplugDoNotTransferOldPlaybackOrFailureToAReusedDeviceId() {
        assertSame(UsbAccessState.NoDevice, usbAccessState(emptyList(), streaming))
        val newDac = pending.copy(attachmentId = 42L)
        assertFalse(access(newDac, streaming) is UsbAccessState.Active)
        val failure = idle.copy(attachmentId = dac.attachmentId, failure = "USB timeout (errno=110)")
        val error = access(dac, failure) as UsbAccessState.Error
        assertEquals("transport", error.code)
        assertEquals(failure.failure, error.message)
        assertTrue(error.canRetry)
        val reconnect = failure.copy(reconnect = true)
        assertFalse(access(dac, reconnect).canRetry)
        assertTrue(access(newDac, reconnect) is UsbAccessState.PermissionRequired)
        assertTrue(access(dac.copy(attachmentId = newDac.attachmentId), reconnect) is UsbAccessState.GrantedStandby)
        val invalid = access(dac.copy(read = UsbDescriptorRead.Failed)) as UsbAccessState.Error
        assertEquals("descriptor", invalid.code)
        assertTrue(invalid.canRetry)
    }

    @Test fun reattachRequiresDriverReadbackAndPreservesConnectErrnoAcrossBindingRaces() {
        val bound = usbRestoreReport(1, intArrayOf(1, 0, 1))
        assertTrue(bound.contains("USBDEVFS_CONNECT not needed"))
        val restored = usbRestoreReport(0, intArrayOf(0, 0, 1))
        assertTrue(restored.contains("Restore IF 0 · USBDEVFS_CONNECT OK"))
        assertTrue(restored.contains("GETDRIVER snd-usb-audio verified"))
        val rebound = usbRestoreReport(1, intArrayOf(0, -16, 1))
        assertTrue(rebound.contains("USBDEVFS_CONNECT errno=16"))
        assertTrue(rebound.contains("snd-usb-audio verified"))
        val unbound = assertThrows(IllegalStateException::class.java) {
            usbRestoreReport(1, intArrayOf(0, 0, 0))
        }
        assertTrue(unbound.message!!.contains("GETDRIVER unbound"))
        val gone = assertThrows(IllegalStateException::class.java) {
            usbRestoreReport(0, intArrayOf(0, -1, -19))
        }
        assertTrue(gone.message!!.contains("USBDEVFS_CONNECT errno=1 · GETDRIVER errno=19"))
    }
}
