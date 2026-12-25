package com.sonora.playback

import com.sonora.core.audio.usb.UsbAudioDescriptorParser
import com.sonora.core.audio.usb.UsbAudioDeviceInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbDescriptorReportTest {
    private fun report(vararg values: Int): String {
        val raw = ByteArray(values.size) { values[it].toByte() }
        val device = UsbAudioDeviceInfo(
            deviceId = 44, vendorId = 0xab, productId = 0xf012,
            manufacturer = "Test", product = "Stereo DAC", serial = "PRIVATE-023",
            hasPermission = true, descriptors = UsbAudioDescriptorParser.parse(raw),
        )
        return usbDescriptorReport(device, raw)
    }

    @Test fun reportsUac1SlotsRatesAndProtocolWithoutSerialOrStrings() {
        val report = report(
            9, 4, 0, 0, 0, 1, 1, 0, 0,
            9, 0x24, 1, 0, 1, 9, 0, 1, 1,
            9, 4, 1, 2, 1, 1, 2, 0, 0,
            7, 0x24, 1, 1, 0, 1, 0,
            11, 0x24, 2, 1, 2, 3, 24, 1, 0, 0x77, 1,
            9, 5, 1, 9, 0x40, 2, 1, 0, 0,
            6, 3, 0x5a, 0, 0x51, 0,
        )
        assertTrue(report.contains("Test Stereo DAC"))
        assertTrue(report.contains("VID:PID 00AB:F012 · USB speed Unknown"))
        assertTrue(report.contains("UAC 1.0 · bcdADC=0x0100 · AC protocol=0x00"))
        assertTrue(report.contains("AS OUT interface=1 alt=2 protocol=0x00 wFormatTag=0x0001"))
        assertTrue(report.contains("bFormatType=0x01 bNrChannels=2 bSubframeSize=3 bBitResolution=24"))
        assertTrue(report.contains("tSamFreq=96000 Hz"))
        assertTrue(report.contains("OUT EP=0x01 sync=Adaptive wMaxPacketSize=576 bInterval=1"))
        assertTrue(report.contains("0009 09 24 01 00 01 09 00 01 01"))
        assertTrue(report.contains("[STRING omitted]"))
        assertFalse(report.contains("5A 00 51 00"))
        assertFalse(report.contains("PRIVATE-023"))
    }

    @Test fun separatesUsbCapabilityAndPowerFromNegotiatedSpeedAndReportsClassEndpoint() {
        val report = report(
            18, 1, 0, 2, 0, 0, 0, 64, 0xab, 0, 0x12, 0xf0, 0, 1, 1, 2, 3, 1,
            9, 2, 70, 0, 2, 1, 0, 0x80, 50,
            9, 4, 0, 0, 0, 1, 1, 0, 0,
            9, 0x24, 1, 0, 1, 9, 0, 1, 1,
            9, 4, 1, 1, 1, 1, 2, 0, 0,
            7, 0x24, 1, 1, 1, 1, 0,
            11, 0x24, 2, 1, 2, 2, 16, 1, 0x80, 0xbb, 0,
            9, 5, 3, 9, 0x80, 1, 1, 0, 0,
            7, 0x25, 1, 1, 1, 1, 0,
        ).substringBefore("Raw descriptors")
        assertTrue(report.contains("USB speed Unknown"))
        assertTrue(report.contains("bcdUSB=0x0200 bMaxPacketSize0=64"))
        assertTrue(report.contains("bMaxPower=50 (100 mA) · bus-powered"))
        assertTrue(report.contains("AC interface=0"))
        assertTrue(report.contains("bTerminalLink=1"))
        assertTrue(report.contains("CS_ENDPOINT bmAttributes=0x01 bLockDelayUnits=1 wLockDelay=1"))
    }

    @Test fun uac2ShowsRawAccessMasksAndClockLinkWithoutGuessingRates() {
        val report = report(
            9, 4, 0, 0, 0, 1, 1, 0x20, 0,
            9, 0x24, 1, 0, 2, 1, 48, 0, 0,
            8, 0x24, 10, 7, 1, 7, 0, 0,
            17, 0x24, 2, 1, 1, 1, 0, 7, 2, 3, 0, 0, 0, 0, 0, 0, 0,
            14, 0x24, 6, 2, 1, 0x0d, 0, 0, 0, 1, 0, 0, 0, 0,
            9, 4, 1, 1, 2, 1, 2, 0x20, 0,
            16, 0x24, 1, 1, 0, 1, 1, 0, 0, 0, 2, 3, 0, 0, 0, 0,
            6, 0x24, 2, 1, 4, 24,
            7, 5, 2, 5, 0, 4, 1,
            7, 5, 0x81, 0x11, 4, 0, 4,
        )
        assertTrue(report.contains("Clock Source ID=7"))
        assertTrue(report.contains("INPUT Terminal ID=1 type=0x0101 channels=2 clock=7"))
        assertTrue(report.contains("Feature Unit ID=2 source=1"))
        assertTrue(report.contains("master bmaControls=0x0000000D mute=true volume=true"))
        assertTrue(report.contains("ch1 bmaControls=0x00000001 mute=true volume=false"))
        assertTrue(report.contains("bSubslotSize=4 bBitResolution=24 clock=7"))
        assertTrue(report.contains("RANGE required"))
        assertFalse(report.contains("48000"))
        assertTrue(report.contains("OUT EP=0x02 sync=Async"))
        assertTrue(report.contains("Feedback IN EP=0x81 maxBytes=4 bInterval=4"))
    }

    @Test fun uac3IdentifiesProtocolWithoutInventingHeaderVersion() {
        val report = report(9, 4, 0, 0, 0, 1, 1, 0x30, 0, 10, 0x24, 1, 4, 10, 0, 0, 0, 0, 0)
        assertTrue(report.contains("UAC 3.0 · inferred from protocol · AC protocol=0x30"))
        assertFalse(report.contains("bcdADC"))
        assertTrue(report.contains("No decoded AudioStreaming OUT formats"))
    }

    @Test fun stopsAtMalformedRecordWithoutReadingPastEndOrLooping() {
        for (length in listOf(0, 1, 9, 255)) {
            val report = report(9, 4, 0, 0, 0, 1, 1, 0, 0, length)
            assertTrue(report.contains("0009  Invalid or truncated descriptor (bLength=$length)"))
        }
    }
}
