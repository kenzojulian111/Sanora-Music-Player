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
        detail="content://private-name",pipeline=NativePipeline(20,200,0,0,false,0,1.0,8.6,93))
    @Test fun matchDoesNotProveHardware() {
        val r=signal.report(3000, Instant.EPOCH)
        assertEquals(listOf(PathStatus.SOURCE_RATE_STREAM_OPENED,PathStatus.EXCLUSIVE_STREAM_OPENED,
            PathStatus.PLATFORM_CONVERSION_SUSPECTED,PathStatus.UNVERIFIED_OUTPUT),r.findings.map { it.id })
        assertFalse(r.findings.last().verified)
        val text=r.exportText("1.2")
        assertTrue("4608.0 kbit/s" in text && "UNVERIFIED" in text)
        assertFalse("private-name" in text || "98765" in text)
        assertEquals(text,signal.report(3000,Instant.EPOCH).exportText("1.2"))
    }
    @Test fun mismatchAndProcessingDisappearOnClose() {
        val changed=signal.copy(clientStream=signal.clientStream.copy(actualRate=48000),pipeline=signal.pipeline!!.copy(taps=320,phases=1))
        assertTrue(changed.report(null).findings.map { it.id }.containsAll(listOf(PathStatus.STREAM_MISMATCH,PathStatus.PROCESSING_ACTIVE)))
        assertEquals(PathStatus.UNVERIFIED_OUTPUT,changed.copy(clientStream=changed.clientStream.copy(streamState="Closed")).report(null).findings.single().id)
        assertEquals("Unavailable",AudioSignalPathDiagnostics().report(null).stages[2].title)
    }
}
