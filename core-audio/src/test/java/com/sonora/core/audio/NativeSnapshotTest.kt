package com.sonora.core.audio

import org.junit.Assert.*
import org.junit.Test

class NativeSnapshotTest {
    private fun snapshot(
        state: EngineState = EngineState.Playing,
        frame: Long = 118_464,
        submitted: Long = 960_000,
        positionMs: Long = 1_234,
        generation: Long = 0,
        direct: Boolean = false,
        rate: Long = 96_000,
        encoding: Long = 22,
    ) = NativeSnapshot(
        longArrayOf(
            state.ordinal.toLong(), 96_000, 24, 2, 2_880_000, frame, submitted,
            positionMs, 30_000, generation, if (direct) 0 else 96_000, if (direct) 0 else 2,
            12, 7, 0, 0, 0, 48_000, 2, 1, 0, if (direct) 1 else 0, 0, rate, encoding,
            128, 2048, 320, 1, 1, 0, 1000000, 860, 93,
        ),
        arrayOf("source PCM", "Started", "I32", "Exclusive", "None", "I32"),
    )

    @Test fun sourceRateSurvivesBothBackendsAndAnIndependentHardwareRate() {
        for (direct in listOf(false, true)) {
            val snapshot = snapshot(direct = direct)
            assertEquals(NativePipeline(128,2048,320,1,true,0,1.0,8.6,93),snapshot.pipeline)
            assertEquals(96_000, snapshot.source.sampleRate)
            assertEquals(30_000L, snapshot.source.durationMs)
            assertEquals(96_000, snapshot.client.requestedRate)
            assertEquals(if (direct) "AudioTrack" else "AAudio", snapshot.client.backend)
            assertEquals(if (direct) null else 96_000, snapshot.client.actualRate)
            assertEquals(48_000, snapshot.hardwareRate)
            assertEquals("None", snapshot.client.requestedPerformanceMode)
        }
    }

    @Test fun requestSurvivesDifferentSourceClientAndHardwareFields() {
        val stream = snapshot(rate = 88_200, encoding = 21).client
        assertEquals(88_200, stream.requestedRate)
        assertEquals("I24", stream.requestedEncoding)
        assertEquals(96_000, stream.actualRate)
        assertEquals("I32", stream.actualEncoding)
        assertEquals("Started", stream.streamState)
    }

    @Test fun pauseAndResumeKeepThePlaybackHeadSeparateFromBufferedFrames() {
        val playing = snapshot()
        val paused = snapshot(state = EngineState.Paused)
        assertEquals(EngineState.Paused, paused.state)
        assertEquals(playing.progress, paused.progress)
        assertEquals(118_464L, paused.progress.actualPlaybackFrame)
        assertEquals(1_234L, paused.progress.positionMs)
        assertEquals(960_000L, paused.progress.ringSubmittedFrames)
        val resumed = snapshot(frame = 214_464, positionMs = 2_234)
        assertEquals(EngineState.Playing, resumed.state)
        assertEquals(2_234L, resumed.progress.positionMs)
        assertEquals(214_464L, resumed.progress.actualPlaybackFrame)
    }

    @Test fun seekAndGaplessSnapshotsUseTheNewTrackGenerationAndPlaybackHead() {
        val sought = snapshot(frame = 1_440_000, submitted = 1_920_000, positionMs = 15_000, generation = 1)
        assertEquals(15_000L, sought.progress.positionMs)
        assertEquals(1_440_000L, sought.progress.actualPlaybackFrame)
        assertEquals(1L, sought.progress.seekGeneration)
        val next = snapshot(frame = 960, submitted = 96_000, positionMs = 10, generation = 2)
        assertEquals(10L, next.progress.positionMs)
        assertEquals(960L, next.progress.actualPlaybackFrame)
        assertEquals(2L, next.progress.seekGeneration)
        assertTrue(next.progress.isSeekable)
    }
}
