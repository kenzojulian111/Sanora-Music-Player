package com.sonora.ui.nowplaying

import com.sonora.core.audio.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class PipelineReportTest {
    private val signal = AudioSignalPathDiagnostics(
        SourceStreamInfo(96000,24,2,100000,"audio/flac"),
        ClientStreamInfo("AAudio",96000,96000,"I24","I24",2,"Exclusive",routedDeviceId=98765),
        PlatformRouteInfo(reportedHardwareRate=48000,candidateName="private-name"),
        detail="content://private-name",buffer=NativeBufferDiagnostics(20,200))
    @Test fun matchDoesNotProveHardware() {
        val r=signal.report(3000, Instant.EPOCH)
        assertEquals(listOf(PathStatus.SOURCE_RATE_STREAM_OPENED,PathStatus.EXCLUSIVE_STREAM_OPENED,
            PathStatus.PLATFORM_CONVERSION_SUSPECTED,PathStatus.UNVERIFIED_OUTPUT),r.findings.map { it.id })
        assertFalse(r.findings.last().verified)
        assertEquals(listOf("Track info", "Decoder", "Output / Transport"), r.stages.map { it.label })
        assertTrue("Ring · 20 / 200 samples" in r.stages[1].facts)
        val text=r.exportText("1.2")
        assertTrue("4608.0 kbit/s" in text && "UNVERIFIED" in text)
        assertFalse("private-name" in text || "98765" in text)
        assertEquals(text,signal.report(3000,Instant.EPOCH).exportText("1.2"))
    }
    @Test fun mismatchAndLiveBufferCountersDisappearOnClose() {
        val changed=signal.copy(clientStream=signal.clientStream.copy(actualRate=48000))
        assertTrue(changed.report(null).findings.any { it.id == PathStatus.STREAM_MISMATCH })
        val closed=changed.copy(clientStream=changed.clientStream.copy(streamState="Closed")).report(null)
        assertEquals(PathStatus.UNVERIFIED_OUTPUT,closed.findings.single().id)
        assertFalse("Ring ·" in closed.exportText("1.2"))
        assertEquals("Unavailable",AudioSignalPathDiagnostics().report(null).stages[1].title)
    }
    @Test fun rawUsbReportsExclusiveSharingAndValidBitsWithinItsContainer() {
        val usb=signal.copy(
            source=signal.source!!.copy(bitsPerSample=32),
            clientStream=ClientStreamInfo(backend="USB isochronous", actualRate=96000,
                actualEncoding="I32", actualValidBits=24, sharingMode="Exclusive (usbfs)",
                streamState="Playing", usbDeviceId=11, outputDeviceName="USB DAC"),
            platformRoute=PlatformRouteInfo())
        val report=usb.report(null)
        assertEquals("Exclusive (usbfs)",report.findings.single { it.id == PathStatus.EXCLUSIVE_STREAM_OPENED }.observed)
        val text=report.exportText("test")
        assertTrue("Sharing · Exclusive (usbfs)" in text)
        assertTrue("Opened valid bits · 24" in text)
        assertTrue("Bit-exact · No · reduced precision" in text)
        val estimate=usb.fidelityScore()
        assertEquals(null,estimate.score)
        assertTrue(("Reduced precision · 32-bit source → 24-bit stream" to 15) in estimate.deductions)
    }
}
