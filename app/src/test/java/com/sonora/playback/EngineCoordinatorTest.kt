package com.sonora.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import com.sonora.core.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class EngineCoordinatorTest {
    @Test fun repeatedUsbEventsReopenOnceAtCurrentHead() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            try {
                val engines=mutableListOf<FakeEngine>()
                val coordinator=EngineCoordinator(mock(Context::class.java),backgroundScope,{ FakeEngine({}).also(engines::add) },{true})
                coordinator.openTrack(mock(Uri::class.java))
                coordinator.seekToMs(43210)
                coordinator.play();runCurrent()
                coordinator.routeChanged();advanceTimeBy(100);coordinator.routeChanged();advanceTimeBy(149);runCurrent()
                assertEquals(1,engines.size)
                advanceTimeBy(1);runCurrent()
                assertEquals(2,engines.size)
                assertEquals(listOf(43210L),engines.last().seeks)
                assertEquals(1,engines.last().plays)
                coordinator.release()
            } finally {Dispatchers.resetMain()}
        }
    }
    private class FakeEngine(private val closed: () -> Unit, val gate: CompletableDeferred<Unit>? = null, val fail: Boolean = false) : SonoraPlaybackEngine {
        override val playbackState = MutableStateFlow(EngineState.Idle)
        override val progress = MutableStateFlow(PlaybackProgress())
        override val diagnostics = MutableStateFlow(AudioSignalPathDiagnostics())
        override val transitions = MutableSharedFlow<TrackTransitionEvent>()
        var closes = 0
        var plays = 0
        val seeks = mutableListOf<Long>()
        override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> {
            gate?.await()
            playbackState.value = if (fail) EngineState.Error else EngineState.Prepared
            return if (fail) Result.failure(SecurityException("SAF permission revoked")) else Result.success(SourceStreamInfo(96000, 24, 2))
        }
        override fun close() { closes++; closed() }
        // Models a queued native play command whose state observer has not caught up yet.
        override fun play() { plays++ }
        override fun pause() { playbackState.value = EngineState.Paused }
        override fun resume() = play()
        override fun stop() { playbackState.value = EngineState.Stopped }
        override fun refreshRoute() = Unit
        override suspend fun seekToMs(positionMs: Long): Result<Unit> {
            seeks += positionMs
            progress.value = progress.value.copy(actualPlaybackFrame = positionMs * 96, positionMs = positionMs, seekGeneration = progress.value.seekGeneration + 1)
            return Result.success(Unit)
        }
        override suspend fun setNextTrack(uri: Uri?) = Result.success(SourceStreamInfo())
    }

    @Test fun fortyConcurrentOpensCloseEachPreviousRendererBeforeConstruction() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            try {
                var owners = 0
                val created = mutableListOf<FakeEngine>()
                val routes = mutableListOf<Boolean>()
                val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, createEngine = { native ->
                    assertEquals("previous renderer closed before creating the next", 0, owners)
                    owners++
                    routes += native
                    FakeEngine({ owners-- }).also(created::add)
                }, flacProbe = { true })
                val uri = mock(Uri::class.java)
                coroutineScope { repeat(40) { index -> launch { assertTrue(coordinator.openTrack(uri, forceMedia3 = index % 2 == 1).isSuccess) } } }
                assertEquals(20, routes.count { it })
                assertEquals(20, routes.count { !it })
                assertEquals(1, owners)
                assertEquals(39, created.sumOf { it.closes })
                coordinator.release()
                assertEquals(0, owners)
                assertTrue(created.all { it.closes == 1 })
            } finally { Dispatchers.resetMain() }
        }
    }

    @Test fun cancelledOpenClosesRendererAndReleasesMutexForRecovery() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            try {
                val first = FakeEngine({}, CompletableDeferred())
                val second = FakeEngine({})
                var count = 0
                val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, { if (count++ == 0) first else second }, { true })
                val uri = mock(Uri::class.java)
                val opening = launch { coordinator.openTrack(uri) }
                runCurrent()
                opening.cancelAndJoin()
                assertEquals(1, first.closes)
                assertTrue(coordinator.openTrack(uri).isSuccess)
                coordinator.release()
                assertEquals(1, second.closes)
            } finally { Dispatchers.resetMain() }
        }
    }

    @Test fun deniedSourceClosesEngineAndPublishesErrorThenRecovers() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            try {
                val bad = FakeEngine({}, fail = true)
                val good = FakeEngine({})
                var count = 0
                val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, { if (count++ == 0) bad else good }, { true })
                val uri = mock(Uri::class.java)
                assertTrue(coordinator.openTrack(uri).isFailure)
                assertEquals(1, bad.closes)
                assertEquals(EngineState.Error, coordinator.state.value)
                assertNull(coordinator.activeEngineType.value)
                assertTrue(coordinator.openTrack(uri).isSuccess)
                assertNull(coordinator.error.value)
                coordinator.release()
            } finally { Dispatchers.resetMain() }
        }
    }

    @Test fun queuedBackendChangesPreservePlayIntentBeforeEnginePublishesPlaying() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            try {
                PlaybackRuntime.backend.value = OutputBackend.AAudio
                val created = mutableListOf<FakeEngine>()
                val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, {
                    FakeEngine({}).also(created::add)
                }, { true })
                assertTrue(coordinator.openTrack(mock(Uri::class.java)).isSuccess)
                coordinator.play()
                runCurrent()
                coordinator.switchBackend(OutputBackend.DirectPcm)
                coordinator.switchBackend(OutputBackend.AAudio)
                runCurrent()
                assertEquals(3, created.size)
                assertTrue(created.all { it.plays == 1 })
                coordinator.release()
            } finally { Dispatchers.resetMain() }
        }
    }

    @Test fun failedFallbackHandoffReleasesOutputBeforeNativeRecovery() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            try {
                var owners = 0
                val created = mutableListOf<FakeEngine>()
                val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, { native ->
                    assertEquals(0, owners)
                    owners++
                    FakeEngine({ owners-- }, fail = !native).also(created::add)
                }, { true })
                val uri = mock(Uri::class.java)
                assertTrue(coordinator.openTrack(uri, forceMedia3 = false).isSuccess)
                assertEquals(ActiveEngineType.NATIVE_FLAC, coordinator.activeEngineType.value)
                assertTrue(coordinator.openTrack(uri, forceMedia3 = true).isFailure)
                assertEquals(0, owners)
                assertNull(coordinator.activeEngineType.value)
                assertTrue(coordinator.openTrack(uri, forceMedia3 = false).isSuccess)
                assertEquals(1, owners)
                coordinator.release()
                assertEquals(0, owners)
                assertTrue(created.all { it.closes == 1 })
            } finally { Dispatchers.resetMain() }
        }
    }

    @Test fun playbackHeadProgressSurvivesPauseResumeSeekAndGaplessTransition() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            try {
                val created = mutableListOf<FakeEngine>()
                val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, {
                    FakeEngine({}).also(created::add)
                }, { true })
                val uri = mock(Uri::class.java)
                val next = mock(Uri::class.java)
                `when`(next.lastPathSegment).thenReturn("next.flac")
                assertTrue(coordinator.openTrack(uri, forceMedia3 = false).isSuccess)
                val engine = created.single()
                val progress = PlaybackProgress(118_464, 960_000, 2_880_000, 1_234, 30_000, 0, true)
                engine.playbackState.value = EngineState.Playing
                engine.progress.value = progress
                runCurrent()
                assertEquals(progress, coordinator.progress.value)
                coordinator.pause()
                runCurrent()
                assertEquals(EngineState.Paused, coordinator.state.value)
                advanceTimeBy(1_000)
                assertEquals(progress, coordinator.progress.value)
                coordinator.resume()
                runCurrent()
                assertEquals(1, engine.plays)
                engine.playbackState.value = EngineState.Playing
                assertTrue(coordinator.seekToMs(15_000).isSuccess)
                assertEquals(listOf(15_000L), engine.seeks)
                assertEquals(1_440_000L, coordinator.progress.value.actualPlaybackFrame)
                assertEquals(15_000L, coordinator.progress.value.positionMs)
                assertTrue(coordinator.setNextTrack(next).isSuccess)
                assertEquals(15_000L, coordinator.progress.value.positionMs)
                val transitions = mutableListOf<TrackTransitionEvent>()
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { coordinator.transitions.collect { transitions += it } }
                val event = TrackTransitionEvent(next, true, 2)
                val nextProgress = progress.copy(actualPlaybackFrame = 960, ringSubmittedFrames = 96_000, positionMs = 10, seekGeneration = 2)
                engine.progress.value = nextProgress
                engine.transitions.emit(event)
                runCurrent()
                assertEquals(listOf(event), transitions)
                assertEquals(nextProgress, coordinator.progress.value)
                assertTrue(coordinator.seekToMs(20).isSuccess)
                assertEquals(listOf(15_000L, 20L), engine.seeks)
                assertEquals(1, created.size)
                assertEquals(0, engine.closes)
                coordinator.release()
                assertEquals(1, engine.closes)
            } finally { Dispatchers.resetMain() }
        }
    }
}
