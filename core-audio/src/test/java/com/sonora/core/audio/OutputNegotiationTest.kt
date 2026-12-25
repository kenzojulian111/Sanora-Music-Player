package com.sonora.core.audio

import kotlinx.coroutines.CancellationException
import com.sonora.core.audio.usb.UsbOutputBlocked
import org.junit.Assert.*
import org.junit.Test

class OutputNegotiationTest {
    private val native = StreamPlan(2, OutputBackend.AAudio, 96000, 21)
    private val mixer = StreamPlan(1, OutputBackend.DirectPcm, 96000, 21, true)
    private val traces = mutableListOf<NegotiationTrace>()

    @Test fun usbClaimDuringNegotiationAbortsBeforeSharedRetryOrCachedFallback() {
        var calls = 0
        assertThrows(UsbOutputBlocked::class.java) {
            negotiateOutput(listOf(native, mixer), 7, false, false, traces::add) { _, shared, _ ->
                calls++
                assertFalse(shared)
                throw UsbOutputBlocked("Direct USB required")
            }
        }
        assertEquals(1, calls)
        assertEquals(RoutePhase.FAILED, traces.last().phase)
    }

    @Test fun exclusiveFailureRetriesSharedWithoutChangingFormatOrRate() {
        val chosen = negotiateOutput(listOf(native, mixer), 7, false, false, traces::add) { candidate, shared, _ ->
            assertEquals(native, candidate)
            if (!shared) checkNativeOpen(-889, true)
            ClientStreamInfo(sharingMode = "Shared")
        }
        assertEquals(native, chosen)
        assertEquals(listOf("Exclusive", "Shared"), traces.last().attempts.map { it.sharing })
        assertEquals(OpenFailure.EXCLUSIVE_UNAVAILABLE, traces.last().attempts.first().failure)
        assertTrue(traces.last().fallbackReason!!.contains("96000"))
        assertTrue(traces.all { it.generation == 7L })
        assertEquals(RoutePhase.STREAM_VERIFIED, traces.last().phase)
        assertNull(traces.first { it.phase == RoutePhase.STREAM_OPENING }.attempts.last().detail)
        assertEquals("Opened", traces.last().attempts.last().detail)
    }

    @Test fun sharedGrantDoesNotRestartTheStream() {
        negotiateOutput(listOf(native), 3, false, false, traces::add) { _, _, _ -> ClientStreamInfo(sharingMode = "Shared") }
        assertEquals(OpenFailure.EXCLUSIVE_UNAVAILABLE, traces.last().attempts.single().failure)
    }

    @Test fun declinedMixerAndFailedReadbackSurviveOrdinaryPlayback() {
        for (result in listOf(MixerRequest(false), MixerRequest(true, false))) {
            negotiateOutput(listOf(mixer, native), 4, false, false, traces::add) { plan, _, record ->
                if (plan.perfect) {
                    record(result)
                    throw OutputRejected(OpenFailure.PLATFORM_REJECTED_REQUEST, "USB preference declined")
                }
                ClientStreamInfo(sharingMode = "Exclusive")
            }
            assertEquals(result, traces.last().attempts.first().mixer)
            assertTrue(traces.last().fallbackReason!!.contains("USB preference declined"))
        }
    }

    @Test fun mixerFreeRejectsSharedDowngradeAndOrdinaryDirectPcm() {
        val directOrdinary = StreamPlan(2, OutputBackend.DirectPcm, 96000, 21)
        val error = assertThrows(IllegalStateException::class.java) {
            negotiateOutput(listOf(native, directOrdinary, mixer), 11, false, true, traces::add) { plan, _, _ ->
                if (plan.perfect) throw OutputRejected(OpenFailure.PLATFORM_REJECTED_REQUEST, "USB preference declined")
                check(plan != directOrdinary) { "ordinary DirectPcm must be skipped in mixer-free mode" }
                ClientStreamInfo(sharingMode = "Shared")
            }
        }
        assertTrue(error.message!!.contains("No mixer-free output"))
        assertEquals(listOf("Exclusive", null), traces.last().attempts.map { it.sharing })
        assertEquals(OpenFailure.EXCLUSIVE_UNAVAILABLE, traces.last().attempts[0].failure)
        assertEquals(RoutePhase.FAILED, traces.last().phase)
    }

    @Test fun mixerFreeAcceptsExclusiveAndConfirmedBitPerfectMixer() {
        val chosen = negotiateOutput(listOf(native), 12, false, true, traces::add) { _, shared, _ ->
            assertEquals(false, shared)
            ClientStreamInfo(sharingMode = "Exclusive")
        }
        assertEquals(native, chosen)
        val chosenMixer = negotiateOutput(listOf(mixer), 13, false, true, traces::add) { _, _, _ ->
            ClientStreamInfo()
        }
        assertEquals(mixer, chosenMixer)
    }

    @Test fun exhaustedFormatsRetainReasonsAndNeverImplySuccess() {
        val choices = listOf(mixer, native, native.copy(encoding = 22), native.copy(rate = 48000))
        assertThrows(IllegalStateException::class.java) {
            negotiateOutput(choices, 9, true, false, traces::add) { plan, _, _ ->
                if (plan.perfect) throw SecurityException("Mixer permission denied")
                checkNativeOpen(when (plan) { native -> -883; choices[2] -> -880; else -> -896 }, false)
                error("unexpected success")
            }
        }
        assertEquals(RoutePhase.FAILED, traces.last().phase)
        assertEquals(listOf(OpenFailure.PERMISSION_DENIED, OpenFailure.FORMAT_UNSUPPORTED,
            OpenFailure.RATE_UNSUPPORTED, OpenFailure.UNKNOWN_OPEN_FAILURE), traces.last().attempts.map { it.failure })
    }

    @Test fun convertedRatePlanIsNeverOpenedWhenSourceRateFails() {
        val converted = native.copy(rate = 48000)
        val error = assertThrows(IllegalStateException::class.java) {
            negotiateOutput(listOf(native, converted), 21, false, false, traces::add, 96000) { candidate, _, _ ->
                check(candidate.rate == 96000) { "converted-rate plan must never be opened" }
                checkNativeOpen(-883, false)
                ClientStreamInfo()
            }
        }
        assertTrue(error.message!!.contains("refusing to upsample or downsample"))
        assertEquals(RoutePhase.FAILED, traces.last().phase)
        assertEquals(listOf(96000), traces.last().attempts.map { it.rate }.distinct())
        assertTrue(traces.last().attempts.none { it.rate == 48000 })
    }

    @Test fun disconnectAndCancellationDoNotTryAnotherEndpoint() {
        var calls = 0
        for (failure in listOf(CancellationException(), OutputRejected(OpenFailure.DEVICE_DISCONNECTED, "detached"))) {
            assertThrows(failure.javaClass) {
                negotiateOutput(listOf(native, mixer), 5, false, false, traces::add) { _, _, _ -> calls++; throw failure }
            }
        }
        assertEquals(2, calls)
        assertEquals(OpenFailure.DEVICE_DISCONNECTED, traces.last().attempts.single().failure)
    }
}
