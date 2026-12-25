package com.sonora.playback

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import com.sonora.core.audio.usb.UsbAudioRouteManager
import com.sonora.core.audio.usb.UsbDescriptorRead
import com.sonora.core.audio.usb.UsbSpeed
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class UsbAudioProbeTest {
    private val context = mock(Context::class.java)
    private val usb = mock(UsbManager::class.java)
    private val device = mock(UsbDevice::class.java)
    private val connection = mock(UsbDeviceConnection::class.java)
    private val raw = byteArrayOf(9, 4, 0, 0, 0, 1, 1, 0, 0, 9, 0x24, 1, 0, 1, 9, 0, 1, 1)
    private var granted = false
    private lateinit var manager: UsbAudioRouteManager
    private lateinit var probe: UsbAudioProbe
    private lateinit var receiver: BroadcastReceiver
    private lateinit var permissionIntent: Intent
    private val info get() = manager.devices.value.single()

    private fun session(permitted: Boolean, block: suspend TestScope.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        granted = permitted
        `when`(context.applicationContext).thenReturn(context)
        `when`(context.packageName).thenReturn("com.sonora")
        `when`(context.getSystemService(UsbManager::class.java)).thenReturn(usb)
        `when`(device.deviceClass).thenReturn(UsbConstants.USB_CLASS_AUDIO)
        `when`(device.deviceId).thenReturn(72)
        `when`(device.deviceName).thenReturn("dac")
        `when`(usb.deviceList).thenReturn(hashMapOf("dac" to device))
        `when`(usb.hasPermission(device)).thenAnswer { granted }
        `when`(usb.openDevice(device)).thenReturn(connection)
        `when`(connection.rawDescriptors).thenReturn(raw)
        manager = UsbAudioRouteManager(context, { UsbSpeed.UNKNOWN }) { action ->
            mock(Intent::class.java, withSettings().defaultAnswer(RETURNS_SELF)).also {
                permissionIntent = it
            }
        }
        probe = UsbAudioProbe(manager)
        try {
            mockConstruction(IntentFilter::class.java).use {
                manager.start()
                val registered = ArgumentCaptor.forClass(BroadcastReceiver::class.java)
                verify(context).registerReceiver(registered.capture(), any(IntentFilter::class.java))
                receiver = registered.value
                block()
            }
        } finally {
            try { manager.stopAndJoin() } finally { Dispatchers.resetMain() }
        }
    }

    private fun detach() {
        val intent = mock(Intent::class.java)
        `when`(intent.action).thenReturn(UsbManager.ACTION_USB_DEVICE_DETACHED)
        @Suppress("DEPRECATION")
        `when`(intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)).thenReturn(device)
        receiver.onReceive(context, intent)
    }

    /** Mock the platform's permission dialog. Capture the request token from the outgoing intent. */
    private fun ask(): Int {
        mockStatic(PendingIntent::class.java).use {
            manager.requestPermission(device.deviceId)
            verify(permissionIntent).setPackage("com.sonora")
            val token = ArgumentCaptor.forClass(Int::class.java)
            verify(permissionIntent).putExtra(eq("com.sonora.core.audio.usb.REQUEST"), token.capture())
            assertEquals(UsbDescriptorRead.WaitingForPermission, info.read)
            return token.value
        }
    }

    private fun permission(token: Int, reported: Boolean = false) {
        val intent = mock(Intent::class.java)
        `when`(intent.action).thenReturn(UsbAudioRouteManager.ACTION_USB_PERMISSION)
        `when`(intent.getIntExtra("com.sonora.core.audio.usb.REQUEST", -1)).thenReturn(token)
        `when`(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)).thenReturn(reported)
        receiver.onReceive(context, intent)
    }

    @Test fun storedGrantReadsOnceWithoutAnyOtherConnectionOperations() = session(true) {
        val result = probe.probe(info)
        assertTrue(result is UsbAudioProbe.Result.Report)
        assertEquals(UsbSpeed.UNKNOWN, info.speed)
        assertTrue(probe.copyText(result)!!.contains("UAC 1.0"))
        verify(usb).openDevice(device)
        verify(connection).rawDescriptors
        verify(connection).close()
        verifyNoMoreInteractions(connection)
        detach()
        assertTrue(probe.devices.value.isEmpty())
        assertNull(probe.copyText(result))
        manager.refresh()
        assertNull(probe.copyText(result))
    }

    @Test fun denialCanBeRetriedAndMissingExtrasFallBackToActualPermission() = session(false) {
        val first = ask()
        val pending = async { probe.probe(info) }
        runCurrent()
        permission(first)
        assertEquals(UsbAudioProbe.Result.Denied, pending.await())
        verify(usb, never()).openDevice(device)
        val second = ask()
        assertNotEquals(first, second)
        granted = true
        permission(second)
        assertTrue(probe.probe(info) is UsbAudioProbe.Result.Report)
        verify(usb).openDevice(device)
        verify(connection).close()
    }

    @Test fun foregroundRefreshAndProbeCannotStartADialogAfterDenialOrReplug() = session(false) {
        permission(ask())
        repeat(3) { manager.refresh() }
        assertEquals(UsbDescriptorRead.Denied, info.read)
        assertEquals(UsbAudioProbe.Result.Denied, probe.probe(info))
        val attachment = info.attachmentId
        detach()
        manager.refresh()
        assertNotEquals(attachment, info.attachmentId)
        assertFalse(info.hasPermission)
        assertEquals(UsbAudioProbe.Result.Denied, probe.probe(info))
        verify(usb, times(1)).requestPermission(eq(device), any())
        verify(usb, never()).openDevice(device)
    }

    @Test fun positiveExtraAloneCannotOpenWithoutPermission() = session(false) {
        permission(ask(), reported = true)
        assertEquals(UsbAudioProbe.Result.Denied, probe.probe(info))
        verify(usb, never()).openDevice(device)
    }

    @Test fun detachCancelsPermissionAndIgnoresLateResultForReusedDeviceId() = session(false) {
        val old = info
        val stale = ask()
        val pending = async { probe.probe(old) }
        runCurrent()
        detach()
        assertEquals(UsbAudioProbe.Result.Detached, pending.await())
        manager.refresh()
        assertNotEquals(old.attachmentId, info.attachmentId)
        assertEquals(UsbAudioProbe.Result.Detached, probe.probe(old))
        val fresh = ask()
        granted = true
        permission(stale, reported = true)
        assertEquals(UsbDescriptorRead.WaitingForPermission, info.read)
        verify(usb, never()).openDevice(device)
        permission(fresh)
        assertTrue(probe.probe(info) is UsbAudioProbe.Result.Report)
    }

    @Test fun emptyAndFailedReadsCloseConnectionAndNeverSupplyClipboardText() = session(true) {
        `when`(connection.rawDescriptors).thenReturn(byteArrayOf()).thenThrow(IllegalStateException("detached"))
        val empty = probe.probe(info)
        assertEquals(UsbAudioProbe.Result.Empty, empty)
        assertNull(probe.copyText(empty))
        val failed = probe.probe(info)
        assertEquals(UsbAudioProbe.Result.Failed, failed)
        assertNull(probe.copyText(failed))
        verify(connection, times(2)).close()
    }

    @Test fun detachDuringReadClosesTheBorrowedConnectionAndDiscardsLateData() = session(true) {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closed = CountDownLatch(1)
        doAnswer {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            raw
        }.`when`(connection).rawDescriptors
        doAnswer { closed.countDown() }.`when`(connection).close()
        val pending = async { probe.probe(info) }
        runCurrent()
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            detach()
        } finally {
            release.countDown()
        }
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        assertEquals(UsbAudioProbe.Result.Detached, pending.await())
        assertTrue(probe.devices.value.isEmpty())
        verify(connection).close()
    }

    @Test fun lostPermissionBroadcastDoesNotBlockAnotherRequest() = session(false) {
        val token = ask()
        advanceUntilIdle()
        assertEquals(UsbDescriptorRead.Denied, info.read)
        assertNotEquals(token, ask())
        verify(usb, never()).openDevice(device)
    }

    @Test fun stopClearsPendingRequestsAndUnregistersExactlyOnce() = session(false) {
        val token = ask()
        manager.stop()
        manager.stop()
        permission(token, reported = true)
        assertTrue(probe.devices.value.isEmpty())
        verify(context).unregisterReceiver(receiver)
        verify(usb, never()).openDevice(device)
    }

    @Test fun stressTestWaitsForPermissionAndNeverOpensAfterDenialOrDetach() = session(false) {
        val denied = ask()
        val first = async { probe.testOpenRelease(info) { fail("unexpected progress") } }
        runCurrent()
        permission(denied)
        assertEquals(UsbAudioProbe.Result.Denied, first.await())
        val stale = ask()
        val second = async { probe.testOpenRelease(info) { fail("unexpected progress") } }
        runCurrent()
        detach()
        granted = true
        permission(stale, reported = true)
        assertEquals(UsbAudioProbe.Result.Detached, second.await())
        verify(usb, never()).openDevice(device)
    }

    @Test fun stressTestRejectsInvalidIdentityAfterExplicitGrantAndKeepsFailureForCopy() = session(false) {
        val token = ask()
        val pending = async { probe.testOpenRelease(info) { fail("unexpected progress") } }
        runCurrent()
        granted = true
        permission(token)
        val report = pending.await()
        assertTrue(report is UsbAudioProbe.Result.TestReport)
        detach()
        assertEquals("U3 FAIL · device identity changed", probe.copyText(report))
        verify(usb).openDevice(device)
        verify(connection).rawDescriptors
        verify(connection).close()
        verifyNoMoreInteractions(connection)
    }
}
