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
    private open class FakeEngine(private val closed: () -> Unit, val gate: CompletableDeferred<Unit>? = null, val fail: Boolean = false) : SonoraPlaybackEngine {
        override val playbackState = MutableStateFlow(EngineState.Idle)
        override val progress = MutableStateFlow(PlaybackProgress())
        override val diagnostics = MutableStateFlow(AudioSignalPathDiagnostics())
        override val transitions = MutableSharedFlow<TrackTransitionEvent>()
        var closes = 0
        var plays = 0
        var openedUri: Uri? = null
        var openedBackend: OutputBackend? = null
        val seeks = mutableListOf<Long>()
        override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> {
            openedUri = uri
            openedBackend = backend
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

    private class FrameEngine(gate: CompletableDeferred<Unit>? = null, val rate: Int = 96000) : FakeEngine({}, gate), FrameSeekable {
        var pausedHead = PlaybackProgress(96_017, 280_000, positionMs = 1_000)
        var rejectSeek = false
        var failWhilePausing = false
        val frameSeeks = mutableListOf<Long>()
        override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> {
            val source = super.open(uri, backend).getOrThrow().copy(sampleRate = rate)
            diagnostics.value = AudioSignalPathDiagnostics(source, ClientStreamInfo(routedDeviceId = 1))
            return Result.success(source)
        }
        override suspend fun pauseForRouteChange(): PlaybackProgress {
            pause()
            if (failWhilePausing) playbackState.value = EngineState.Error
            return pausedHead
        }
        override fun close() {
            super.close()
            diagnostics.value = diagnostics.value.copy(negotiation = NegotiationTrace(1, RoutePhase.CLOSED))
        }
        override suspend fun seekToFrame(frame: Long): Result<Unit> {
            frameSeeks += frame
            if (rejectSeek) return Result.failure(IllegalStateException("Frame unavailable"))
            progress.value = PlaybackProgress(actualPlaybackFrame = frame, positionMs = frame * 1000 / rate)
            return Result.success(Unit)
        }
    }

    private fun handoffTest(
        vararg engines: FrameEngine,
        preferences: BackendStore? = null,
        block: suspend TestScope.(EngineCoordinator) -> Unit,
    ) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            var created = 0
            val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, {
                if (created > 0) assertEquals(1, engines[created - 1].closes)
                engines[created++]
            }, { true }, preferences = preferences)
            try {
                coordinator.outputsChanged(mapOf(1 to 2))
                coordinator.openTrack(mock(Uri::class.java)).getOrThrow()
                coordinator.play()
                runCurrent()
                block(coordinator)
                assertEquals(engines.size, created)
            } finally {
                coordinator.release()
                Dispatchers.resetMain()
            }
        }
    }

    @Test fun failingWhileCapturingTheHeadRequiresExplicitPlay() {
        val second = FrameEngine()
        handoffTest(FrameEngine().apply { failWhilePausing = true }, second) { coordinator ->
            coordinator.routeChanged()
            advanceTimeBy(151)
            assertEquals(listOf(96_017L), second.frameSeeks)
            assertEquals(0, second.plays)
            coordinator.play()
            runCurrent()
            assertEquals(1, second.plays)
        }
    }

    @Test fun releasePublishesFinalDiagnosticsAfterCollectorsStop() {
        val output = FrameEngine()
        handoffTest(output) { coordinator ->
            output.diagnostics.value = output.diagnostics.value.copy(negotiation = NegotiationTrace(1, RoutePhase.ACTIVE))
            runCurrent()
            assertEquals(RoutePhase.ACTIVE, coordinator.diagnostics.value.negotiation?.phase)
            coordinator.release()
            assertEquals(RoutePhase.CLOSED, coordinator.diagnostics.value.negotiation?.phase)
        }
    }

    @Test fun duplicateAndLateDeviceCallbacksPreserveTheNewRenderer() {
        val second = FrameEngine()
        handoffTest(FrameEngine(), second) { coordinator ->
            val connected = mapOf(1 to 2, 7 to 22)
            coordinator.outputsChanged(connected)
            advanceTimeBy(151)
            assertEquals(listOf(96_017L), second.frameSeeks)
            assertEquals(96_017L, coordinator.progress.value.actualPlaybackFrame)
            assertEquals(1, second.plays)
            coordinator.outputsChanged(connected)
            coordinator.outputsChanged(mapOf(1 to 2))
            advanceTimeBy(300)
            assertEquals(0, second.closes)
        }
    }

    @Test fun interruptedHandoffKeepsThePausedFrameAndHonorsPause() {
        val stale = FrameEngine(CompletableDeferred())
        val latest = FrameEngine()
        handoffTest(FrameEngine(), stale, latest) { coordinator ->
            coordinator.routeChanged()
            advanceTimeBy(151)
            assertNotNull(stale.openedUri)
            coordinator.routeChanged()
            coordinator.pause()
            advanceTimeBy(151)
            assertEquals(1, stale.closes)
            assertEquals(0, stale.plays)
            assertEquals(listOf(96_017L), latest.frameSeeks)
            assertEquals(0, latest.plays)
        }
    }

    @Test fun pauseDuringSuspendedOpenRevokesAutoResume() {
        val gate = CompletableDeferred<Unit>()
        val second = FrameEngine(gate)
        handoffTest(FrameEngine(), second) { coordinator ->
            coordinator.routeChanged()
            advanceTimeBy(151)
            coordinator.pause()
            gate.complete(Unit)
            runCurrent()
            assertEquals(listOf(96_017L), second.frameSeeks)
            assertEquals(0, second.plays)
        }
    }

    @Test fun routeChangeAcrossGaplessBoundaryRestoresTheAudibleTrack() {
        val first = FrameEngine()
        val second = FrameEngine()
        handoffTest(first, second) { coordinator ->
            val next = mock(Uri::class.java)
            coordinator.setNextTrack(next).getOrThrow()
            first.pausedHead = PlaybackProgress(actualPlaybackFrame = 41, seekGeneration = 1)
            coordinator.routeChanged()
            advanceTimeBy(151)
            assertSame(next, second.openedUri)
            assertEquals(listOf(41L), second.frameSeeks)
        }
    }

    @Test fun failedRestoreClosesOutputWithoutPlayingFromZero() {
        val second = FrameEngine().apply { rejectSeek = true }
        handoffTest(FrameEngine(), second) { coordinator ->
            coordinator.routeChanged()
            advanceTimeBy(151)
            assertEquals(0, second.plays)
            assertEquals(1, second.closes)
            assertEquals(EngineState.Error, coordinator.state.value)
            assertEquals("Frame unavailable", coordinator.error.value)
            assertNull(coordinator.activeEngineType.value)
        }
    }

    @Test fun changedSourceRateUsesTimeInsteadOfReplayingTheOldFrameNumber() {
        val second = FrameEngine(rate = 48000)
        handoffTest(FrameEngine(), second) { coordinator ->
            coordinator.routeChanged()
            advanceTimeBy(151)
            assertEquals(listOf(1_000L), second.seeks)
            assertTrue(second.frameSeeks.isEmpty())
        }
    }

    @Test fun seekDuringHandoffReplacesTheOldTargetBeforePlayback() {
        val stale = FrameEngine(CompletableDeferred())
        val latest = FrameEngine()
        handoffTest(FrameEngine(), stale, latest) { coordinator ->
            coordinator.routeChanged()
            advanceTimeBy(151)
            coordinator.seekToFrame(23_789, 96000).getOrThrow()
            advanceTimeBy(300)
            assertEquals(0, stale.plays)
            assertEquals(listOf(23_789L), latest.frameSeeks)
            assertEquals(1, latest.plays)
        }
    }

    @Test fun stopDuringHandoffPreventsResurrection() {
        val stale = FrameEngine(CompletableDeferred())
        handoffTest(FrameEngine(), stale) { coordinator ->
            coordinator.routeChanged()
            advanceTimeBy(151)
            coordinator.stop()
            runCurrent()
            coordinator.routeChanged()
            advanceTimeBy(300)
            assertEquals(EngineState.Stopped, coordinator.state.value)
            assertEquals(1, stale.closes)
            assertEquals(0, stale.plays)
        }
    }

    @Test fun trackChangeInvalidatesDelayedRoute() {
        val second = FrameEngine()
        handoffTest(FrameEngine(), second) { coordinator ->
            coordinator.routeChanged()
            advanceTimeBy(100)
            val uri = mock(Uri::class.java)
            coordinator.openTrack(uri).getOrThrow()
            advanceTimeBy(200)
            assertSame(uri, second.openedUri)
            assertEquals(0, second.closes)
            assertEquals(0, second.plays)
        }
    }

    @Test fun routeRecoveryAfterEngineErrorWaitsForExplicitPlay() {
        val first = FrameEngine()
        val second = FrameEngine()
        handoffTest(first, second) { coordinator ->
            first.playbackState.value = EngineState.Error
            runCurrent()
            coordinator.routeChanged()
            advanceTimeBy(151)
            assertEquals(listOf(96_017L), second.frameSeeks)
            assertEquals(0, second.plays)
            coordinator.play()
            runCurrent()
            assertEquals(1, second.plays)
        }
    }

    @Test fun wakeFollowsActivePlaybackAndReleasesOnPauseEndErrorStopAndTeardown() {
        val engine = FrameEngine()
        handoffTest(engine) { coordinator ->
            val changes = mutableListOf<Boolean>()
            backgroundScope.launch { coordinator.needsWake.collect { changes += it } }
            runCurrent()
            assertEquals(listOf(true), changes)
            fun render() {
                engine.playbackState.value = EngineState.Playing
                runCurrent()
                engine.playbackState.value = EngineState.Draining
                runCurrent()
            }
            render()
            coordinator.pause()
            runCurrent()
            coordinator.resume()
            runCurrent()
            render()
            engine.playbackState.value = EngineState.Stopped
            runCurrent()
            render()
            coordinator.stop()
            runCurrent()
            assertEquals(listOf(true, false, true, false, true, false), changes)
        }
        for (error in listOf(false, true)) {
            val last = FrameEngine()
            handoffTest(last) { coordinator ->
                val changes = mutableListOf<Boolean>()
                last.playbackState.value = EngineState.Playing
                runCurrent()
                backgroundScope.launch { coordinator.needsWake.collect { changes += it } }
                runCurrent()
                if (error) last.playbackState.value = EngineState.Error else coordinator.release()
                runCurrent()
                assertEquals(listOf(true, false), changes)
            }
        }
    }

    @Test fun transientFocusChangesKeepIntentAcrossRouteAndRespectLaterPause() {
        val second = FrameEngine()
        handoffTest(FrameEngine(), second) { coordinator ->
            coordinator.setFocusSuppressed(true)
            coordinator.setFocusSuppressed(true)
            coordinator.routeChanged()
            advanceTimeBy(151)
            assertTrue(coordinator.focusSuppressed.value)
            assertEquals(0, second.plays)
            coordinator.setFocusSuppressed(false)
            coordinator.setFocusSuppressed(false)
            runCurrent()
            assertEquals(1, second.plays)
            coordinator.setFocusSuppressed(true)
            coordinator.pause()
            coordinator.setFocusSuppressed(false)
            runCurrent()
            assertFalse(coordinator.focusSuppressed.value)
            assertEquals(1, second.plays)
        }
    }

    @Test fun replacingServiceWaitsForOldOwnerEvenWhenSwitchingToMedia3() {
        val first = FrameEngine()
        handoffTest(first) { coordinator ->
            val replacement = FakeEngine({})
            val next = EngineCoordinator(mock(Context::class.java), backgroundScope, { native ->
                assertFalse(native)
                assertEquals(1, first.closes)
                replacement
            }, { true })
            try {
                val opening = async { next.openTrack(mock(Uri::class.java), forceMedia3 = true) }
                runCurrent()
                assertFalse(opening.isCompleted)
                assertNull(replacement.openedUri)
                coordinator.release()
                opening.await().getOrThrow()
                assertEquals(ActiveEngineType.MEDIA3_FALLBACK, next.activeEngineType.value)
            } finally { next.release() }
        }
    }

    @Test fun stopRetiresTheRendererAndReplayReopensTheSameSourceAtZero() {
        val first = FrameEngine()
        val second = FrameEngine()
        handoffTest(first, second) { coordinator ->
            coordinator.seekToFrame(1_234, 96000).getOrThrow()
            coordinator.stop()
            runCurrent()
            assertEquals(1, first.closes)
            assertNull(coordinator.activeEngineType.value)
            assertEquals(EngineState.Stopped, coordinator.state.value)
            coordinator.play()
            runCurrent()
            assertSame(first.openedUri, second.openedUri)
            assertEquals(0, coordinator.progress.value.actualPlaybackFrame)
            assertEquals(1, second.plays)
        }
    }

    @Test fun seekAfterEofReopensAndIgnoresUpdatesFromRetiredTrack() {
        val first = FrameEngine()
        val second = FrameEngine()
        handoffTest(first, second) { coordinator ->
            first.playbackState.value = EngineState.Stopped
            runCurrent()
            coordinator.pause()
            runCurrent()
            coordinator.seekToFrame(11_111, 96000).getOrThrow()
            first.progress.value = PlaybackProgress(444_444)
            first.playbackState.value = EngineState.Error
            runCurrent()
            assertSame(first.openedUri, second.openedUri)
            assertEquals(11_111, coordinator.progress.value.actualPlaybackFrame)
            assertNull(coordinator.error.value)
            assertEquals(0, second.plays)
        }
    }

    @Test fun stopInterruptsPendingSourceOpenAndLeavesTheSessionUsable() {
        val pending = FrameEngine(CompletableDeferred())
        val replacement = FrameEngine()
        handoffTest(FrameEngine(), pending, replacement) { coordinator ->
            val opening = async { coordinator.openTrack(mock(Uri::class.java)) }
            runCurrent()
            assertNotNull(pending.openedUri)
            coordinator.stop()
            runCurrent()
            assertTrue(opening.isCompleted)
            assertTrue(opening.await().exceptionOrNull() is CancellationException)
            assertEquals(1, pending.closes)
            assertEquals(0, pending.plays)
            assertEquals(EngineState.Stopped, coordinator.state.value)
            assertNull(coordinator.error.value)
            coordinator.play()
            runCurrent()
            assertSame(pending.openedUri, replacement.openedUri)
            assertEquals(1, replacement.plays)
        }
    }

    @Test fun rapidForwardThenBackwardSeeksUseTheLastPositionBeforeRerouting() {
        val first = FrameEngine()
        val replacement = FrameEngine()
        handoffTest(first, replacement) { coordinator ->
            val positions = listOf(68_000L, 50_000L, 6_001L, 9_005L, 210L)
            positions.map { ms -> async { coordinator.seekToMs(ms) } }.awaitAll().forEach { it.getOrThrow() }
            runCurrent()
            assertEquals(positions.last(), coordinator.progress.value.positionMs)
            first.pausedHead = coordinator.progress.value
            coordinator.routeChanged()
            advanceTimeBy(151)
            assertEquals(listOf(210L * 96), replacement.frameSeeks)
            assertEquals(1, replacement.plays)
        }
    }

    @Test fun localLossyPreservesAutoButHonorsExplicitPcmWhilePaused() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            val bridges = mutableListOf<FakeEngine>()
            val coordinator = EngineCoordinator(
                mock(Context::class.java), backgroundScope,
                { FakeEngine({}) }, { false },
                createBridgeEngine = { FakeEngine({}).also(bridges::add) },
            )
            try {
                val uri = mock(Uri::class.java)
                `when`(uri.scheme).thenReturn("content")
                `when`(uri.lastPathSegment).thenReturn("track.mp3")
                coordinator.openTrack(uri, forceMedia3 = false).getOrThrow()
                assertEquals(ActiveEngineType.PCM_BRIDGE, coordinator.activeEngineType.value)
                assertEquals(OutputBackend.Auto, bridges.single().openedBackend)
                coordinator.seekToMs(3210L).getOrThrow()
                coordinator.switchBackend(OutputBackend.DirectPcm)
                runCurrent()
                assertEquals(2, bridges.size)
                assertEquals(OutputBackend.DirectPcm, bridges.last().openedBackend)
                assertEquals(listOf(3210L), bridges.last().seeks)
                assertEquals(0, bridges.last().plays)
                assertEquals(OutputBackendUiState(OutputBackend.DirectPcm), coordinator.outputBackend.value)
                // Native output is not negotiated until play(). A seek during pause must survive rejection.
                coordinator.seekToMs(7888L).getOrThrow()
                coordinator.play()
                runCurrent()
                assertEquals(1, bridges[1].plays)
                assertTrue(coordinator.outputBackend.value.isSwitching)
                bridges[1].playbackState.value = EngineState.Error
                runCurrent()
                assertEquals(3, bridges.size)
                assertEquals(OutputBackend.Auto, bridges.last().openedBackend)
                assertEquals(listOf(7888L), bridges.last().seeks)
                assertEquals(1, bridges.last().plays)
                assertFalse(coordinator.outputBackend.value.isSwitching)
                assertFalse(coordinator.outputBackend.value.switchError.isNullOrBlank())
                assertNull(coordinator.error.value)
            } finally {
                coordinator.release()
                Dispatchers.resetMain()
            }
        }
    }

    @Test fun alacInM4aUsesMedia3AndNeverConstructsThePcm16Bridge() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            val selected = mutableListOf<Boolean>()
            val uri = mock(Uri::class.java)
            `when`(uri.scheme).thenReturn("content")
            `when`(uri.lastPathSegment).thenReturn("album.m4a")
            val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope,
                { native -> selected += native; FakeEngine({}) }, { false },
                createBridgeEngine = { error("ALAC must not enter the PCM16 bridge") })
            try {
                coordinator.openTrack(uri, forceMedia3 = false, trackMime = "audio/mp4; codecs=alac").getOrThrow()
                assertEquals(listOf(false), selected)
                assertEquals(ActiveEngineType.MEDIA3_FALLBACK, coordinator.activeEngineType.value)
            } finally { coordinator.release(); Dispatchers.resetMain() }
        }
    }

    @Test fun strictModeAdmitsThePcmBridgeForExclusiveOutputNegotiation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            val bridge = FakeEngine({})
            val uri = mock(Uri::class.java)
            `when`(uri.scheme).thenReturn("content")
            `when`(uri.lastPathSegment).thenReturn("track.opus")
            val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope,
                { error("Expected native PCM bridge") }, { false }, createBridgeEngine = { bridge },
                preferences = FakeBackendStore(mixerFree = true))
            try {
                coordinator.openTrack(uri, forceMedia3 = false).getOrThrow()
                assertEquals(ActiveEngineType.PCM_BRIDGE, coordinator.activeEngineType.value)
                assertEquals(OutputBackend.Auto, bridge.openedBackend)
            } finally { coordinator.release(); Dispatchers.resetMain() }
        }
    }

    @Test fun driveFlacMagicOpensItsOriginalIdentityOnNativeWithAutoIntact() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            val nativeEngine = FakeEngine({})
            val uri = mock(Uri::class.java)
            `when`(uri.scheme).thenReturn("drive")
            `when`(uri.authority).thenReturn("public-file")
            val choices = mutableListOf<Boolean>()
            val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope,
                { native -> choices += native; nativeEngine },
                resolveDrive = { DriveStream.Resolved("https://drive.invalid/audio", isFlac = true) })
            try {
                coordinator.openTrack(uri, forceMedia3 = false, trackMime = "application/octet-stream").getOrThrow()
                assertEquals(listOf(true), choices)
                assertSame(uri, nativeEngine.openedUri)
                assertEquals(OutputBackend.Auto, nativeEngine.openedBackend)
                assertEquals(ActiveEngineType.NATIVE_FLAC, coordinator.activeEngineType.value)
            } finally { coordinator.release(); Dispatchers.resetMain() }
        }
    }

    @Test fun failedNativeDriveFlacFallsBackWithAnAccurateReasonAndResolvedHttpUri() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            mockStatic(Uri::class.java).use { uriApi ->
                val uri = mock(Uri::class.java)
                val httpUri = mock(Uri::class.java)
                val url = "https://drive.invalid/audio"
                `when`(uri.scheme).thenReturn("drive")
                `when`(uri.authority).thenReturn("public-file")
                uriApi.`when`<Uri> { Uri.parse(url) }.thenReturn(httpUri)
                val fallback = FakeEngine({})
                val choices = mutableListOf<Boolean>()
                val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, { native ->
                    choices += native
                    if (native) object : FakeEngine({}) {
                        override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> =
                            Result.failure(java.io.IOException("Native FLAC unavailable"))
                    } else fallback
                }, resolveDrive = { DriveStream.Resolved(url, isFlac = true) })
                try {
                    coordinator.openTrack(uri, forceMedia3 = false, trackMime = "audio/flac").getOrThrow()
                    assertEquals(listOf(true, false), choices)
                    assertSame(httpUri, fallback.openedUri)
                    val reason = coordinator.diagnostics.value.fallbackReason!!
                    assertTrue(reason.contains("Google Drive FLAC"))
                    assertTrue(reason.contains("native FLAC failed"))
                    assertFalse(reason.contains("not identified"))
                } finally { coordinator.release(); Dispatchers.resetMain() }
            }
        }
    }

    @Test fun media3ReasonSurvivesLiveUpdatesAndNativeReasonIsPreserved() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            var identified = false
            val created = mutableListOf<FakeEngine>()
            val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope,
                { FakeEngine({}).also(created::add) }, { identified })
            try {
                val uri = mock(Uri::class.java)
                coordinator.openTrack(uri, forceMedia3 = false).getOrThrow()
                assertEquals(ActiveEngineType.MEDIA3_FALLBACK, coordinator.activeEngineType.value)
                assertTrue(coordinator.diagnostics.value.fallbackReason!!.contains("outside the native FLAC"))
                identified = true
                coordinator.openTrack(uri, forceMedia3 = true).getOrThrow()
                created.last().diagnostics.value = AudioSignalPathDiagnostics(detail = "buffering", fallbackReason = "generic")
                runCurrent()
                assertEquals("Media3 compatibility playback requested", coordinator.diagnostics.value.fallbackReason)
                assertEquals("buffering", coordinator.diagnostics.value.detail)
                coordinator.openTrack(uri, forceMedia3 = false).getOrThrow()
                created.last().diagnostics.value = AudioSignalPathDiagnostics(fallbackReason = "Exclusive unavailable")
                runCurrent()
                assertEquals("Exclusive unavailable", coordinator.diagnostics.value.fallbackReason)
            } finally {
                coordinator.release()
                Dispatchers.resetMain()
            }
        }
    }

    @Test fun media3PreparationTimeoutClosesOutputAndEndsBuffering() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            val stalled = object : FakeEngine({}) {
                override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> =
                    withTimeout(15_000) { awaitCancellation() }
            }
            val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, { stalled }, { false })
            try {
                assertTrue(coordinator.openTrack(mock(Uri::class.java)).isFailure)
                assertEquals(EngineState.Error, coordinator.state.value)
                assertEquals("Source preparation timed out", coordinator.error.value)
                assertEquals(1, stalled.closes)
                assertNull(coordinator.activeEngineType.value)
            } finally {
                coordinator.release()
                Dispatchers.resetMain()
            }
        }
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

    private class FakeBackendStore(var mixerFree: Boolean = false, initial: OutputBackend = OutputBackend.Auto) : BackendStore {
        private var saved = initial
        override suspend fun policy() = OutputPolicy(saved, PlatformRouteInfo(
            settings = DeviceSettings("speaker", locked = true, backend = saved, mixerFree = mixerFree),
        ))
        override suspend fun save(backend: OutputBackend, route: String?): String {
            saved = backend
            return route ?: "speaker"
        }
    }

    private fun FrameEngine.reportOutput(label: String, actualRate: Int? = rate) {
        diagnostics.value = diagnostics.value.copy(clientStream = ClientStreamInfo(label, actualRate = actualRate))
    }

    private fun FrameEngine.rejectOutput() {
        diagnostics.value = diagnostics.value.copy(negotiation = NegotiationTrace(1, RoutePhase.FAILED),
            detail = "No compatible output")
        playbackState.value = EngineState.Error
    }

    @Test fun autoReachesTheNegotiatorAndRetriesPcmAtSameHeadWithoutChangingSavedPolicy() {
        val first = FrameEngine()
        val next = FrameEngine()
        val store = FakeBackendStore()
        handoffTest(first, next, preferences = store) { coordinator ->
            assertEquals(OutputBackend.Auto, first.openedBackend)
            first.progress.value = first.pausedHead
            first.rejectOutput()
            runCurrent()
            assertEquals(OutputBackend.DirectPcm, next.openedBackend)
            assertEquals(listOf(96_017L), next.frameSeeks)
            assertEquals(1, next.plays)
            next.reportOutput("AudioTrack")
            next.playbackState.value = EngineState.Playing
            runCurrent()
            assertEquals(OutputBackend.Auto, store.read())
            assertEquals(OutputBackendUiState(OutputBackend.Auto, activeBackend = "AudioTrack"), coordinator.outputBackend.value)
            assertNull(coordinator.error.value)
        }
    }

    @Test fun failedExclusiveAndPerfectStreamsNeverEscapeToMedia3() {
        val first = FrameEngine()
        val next = FrameEngine()
        handoffTest(first, next, preferences = FakeBackendStore(mixerFree = true)) { coordinator ->
            first.rejectOutput()
            runCurrent()
            assertEquals(OutputBackend.DirectPcm, next.openedBackend)
            next.rejectOutput()
            runCurrent()
            assertEquals(EngineState.Error, coordinator.state.value)
            assertEquals("No compatible output", coordinator.error.value)
            assertEquals(ActiveEngineType.NATIVE_FLAC, coordinator.activeEngineType.value)
        }
    }

    @Test fun pcmSelectionKeepsTheActualUsbTransportName() {
        val first = FrameEngine()
        val next = FrameEngine()
        handoffTest(first, next) { coordinator ->
            coordinator.switchBackend(OutputBackend.DirectPcm)
            runCurrent()
            next.reportOutput("USB isochronous")
            next.playbackState.value = EngineState.Playing
            runCurrent()
            assertEquals(OutputBackendUiState(OutputBackend.DirectPcm, activeBackend = "USB isochronous"),
                coordinator.outputBackend.value)
        }
    }

    @Test fun switchingToAutoAcceptsCustomUsbInsteadOfRequiringAAudio() {
        val first = FrameEngine()
        val usb = FrameEngine()
        handoffTest(first, usb, preferences = FakeBackendStore(initial = OutputBackend.AAudio)) { coordinator ->
            first.reportOutput("AAudio")
            first.playbackState.value = EngineState.Playing
            runCurrent()
            coordinator.switchBackend(OutputBackend.Auto)
            runCurrent()
            assertEquals(OutputBackend.Auto, usb.openedBackend)
            usb.reportOutput("USB isochronous")
            usb.playbackState.value = EngineState.Playing
            runCurrent()
            assertEquals(OutputBackendUiState(OutputBackend.Auto, activeBackend = "USB isochronous"), coordinator.outputBackend.value)
            assertNull(coordinator.outputBackend.value.switchError)
        }
    }

    @Test fun flacDecoderFailureRespectsStrictRouteAndReportsAutomaticFallback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            val store = FakeBackendStore(mixerFree = true)
            val attempts = mutableListOf<Boolean>()
            val uri = mock(Uri::class.java)
            val coordinator = EngineCoordinator(mock(Context::class.java), backgroundScope, { native ->
                attempts += native
                // First two native preparations fail. A later strict reopen has a working decoder.
                if (native && attempts.count { it } <= 2) object : FakeEngine({}) {
                    override suspend fun open(uri: Uri, backend: OutputBackend): Result<SourceStreamInfo> =
                        Result.failure(IllegalStateException("Failed to decode input"))
                } else FakeEngine({})
            }, { true }, preferences = store)
            try {
                assertTrue(coordinator.openTrack(uri).isFailure)
                assertTrue(coordinator.openTrack(uri, forceMedia3 = true).isFailure)
                assertEquals(listOf(true), attempts)
                assertTrue(coordinator.diagnostics.value.platformRoute.settings!!.mixerFree)
                store.mixerFree = false
                coordinator.openTrack(uri).getOrThrow()
                assertEquals(listOf(true, true, false), attempts)
                assertEquals(ActiveEngineType.MEDIA3_FALLBACK, coordinator.activeEngineType.value)
                assertTrue(coordinator.diagnostics.value.fallbackReason!!.contains("native lossless decoder failed"))
                store.mixerFree = true
                coordinator.bitPerfectModeChanged()
                runCurrent()
                assertEquals(listOf(true, true, false, true), attempts)
                assertEquals(ActiveEngineType.NATIVE_FLAC, coordinator.activeEngineType.value)
                assertEquals(EngineState.Prepared, coordinator.state.value)
            } finally {
                coordinator.release()
                Dispatchers.resetMain()
            }
        }
    }

    @Test fun backendSelectionIsImmediateButWaitsForLiveOutputAndIgnoresRapidTaps() {
        val initial = FrameEngine()
        val oboe = FrameEngine()
        val pcm = FrameEngine()
        handoffTest(initial, oboe, pcm) { coordinator ->
            val state = coordinator.outputBackend
            assertEquals(OutputBackend.Auto, state.value.selectedBackend)
            // The first play command is queued; its Playing callback hasn't arrived yet.
            coordinator.switchBackend(OutputBackend.AAudio)
            assertEquals(OutputBackendUiState(OutputBackend.AAudio, isSwitching = true), state.value)
            coordinator.switchBackend(OutputBackend.DirectPcm)
            runCurrent()
            assertEquals(OutputBackend.AAudio, oboe.openedBackend)
            assertNull(pcm.openedUri)
            assertEquals(1, oboe.plays)
            assertEquals(listOf(initial.pausedHead.actualPlaybackFrame), oboe.frameSeeks)

            oboe.playbackState.value = EngineState.Playing
            oboe.reportOutput("AAudio", actualRate = null)
            runCurrent()
            assertTrue(state.value.isSwitching)
            assertNull(state.value.activeBackend)
            oboe.reportOutput("AAudio")
            runCurrent()
            assertEquals(OutputBackendUiState(OutputBackend.AAudio, activeBackend = "AAudio"), state.value)

            coordinator.switchBackend(OutputBackend.DirectPcm)
            assertEquals(OutputBackend.DirectPcm, state.value.selectedBackend)
            assertTrue(state.value.isSwitching)
            runCurrent()
            assertEquals(OutputBackend.DirectPcm, pcm.openedBackend)
            assertEquals(1, pcm.plays)
            oboe.reportOutput("AudioTrack") // Late callback from the retired renderer.
            runCurrent()
            assertNull(state.value.activeBackend)
            pcm.reportOutput("AudioTrack")
            runCurrent()
            assertTrue(state.value.isSwitching)
            pcm.playbackState.value = EngineState.Playing
            runCurrent()
            assertEquals(OutputBackendUiState(OutputBackend.DirectPcm, activeBackend = "AudioTrack"), state.value)
        }
    }

    @Test fun failedBackendRestoreRollsBackToActualOutputAndResumesAtExactFrame() {
        val store = FakeBackendStore()
        val original = FrameEngine()
        val rejected = FrameEngine().apply { rejectSeek = true }
        val recovered = FrameEngine()
        handoffTest(original, rejected, recovered, preferences = store) { coordinator ->
            original.playbackState.value = EngineState.Playing
            original.reportOutput("AAudio")
            runCurrent()
            assertEquals(OutputBackendUiState(OutputBackend.Auto, activeBackend = "AAudio"), coordinator.outputBackend.value)
            coordinator.switchBackend(OutputBackend.DirectPcm)
            runCurrent()
            assertEquals(OutputBackend.DirectPcm, rejected.openedBackend)
            assertEquals(0, rejected.plays)
            assertEquals(OutputBackend.AAudio, recovered.openedBackend)
            assertEquals(original.openedUri, recovered.openedUri)
            assertEquals(listOf(original.pausedHead.actualPlaybackFrame), recovered.frameSeeks)
            assertEquals(1, recovered.plays)
            recovered.reportOutput("AAudio")
            recovered.playbackState.value = EngineState.Playing
            runCurrent()
            val state = coordinator.outputBackend.value
            assertFalse(state.isSwitching)
            assertEquals(OutputBackend.AAudio, state.selectedBackend)
            assertEquals("AAudio", state.activeBackend)
            assertFalse(state.switchError.isNullOrBlank())
            assertEquals(OutputBackend.AAudio, store.read())
        }
    }

    @Test fun preparedCandidateReportingTheWrongOutputCannotConfirmTheSwitch() {
        val original = FrameEngine()
        val candidate = FrameEngine()
        val recovered = FrameEngine()
        handoffTest(original, candidate, recovered) { coordinator ->
            original.playbackState.value = EngineState.Playing
            original.reportOutput("AudioTrack")
            runCurrent()
            coordinator.switchBackend(OutputBackend.AAudio)
            runCurrent()
            candidate.reportOutput("AudioTrack")
            candidate.playbackState.value = EngineState.Playing
            runCurrent()
            assertEquals(1, candidate.closes)
            assertEquals(OutputBackend.DirectPcm, recovered.openedBackend)
            recovered.reportOutput("AudioTrack")
            recovered.playbackState.value = EngineState.Playing
            runCurrent()
            val state = coordinator.outputBackend.value
            assertEquals(OutputBackend.DirectPcm, state.selectedBackend)
            assertEquals("AudioTrack", state.activeBackend)
            assertFalse(state.switchError.isNullOrBlank())
        }
    }

    @Test fun backendPreferenceSurvivesServiceRecreationWithoutClaimingAnOpenStream() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        mockStatic(Log::class.java).use {
            try {
                val store = FakeBackendStore()
                fun service() = EngineCoordinator(mock(Context::class.java), backgroundScope, preferences = store)
                val first = service()
                // A pending startup preference read must not overwrite the new selection.
                first.switchBackend(OutputBackend.DirectPcm)
                runCurrent()
                assertEquals(OutputBackend.DirectPcm, store.read())
                first.release()
                val next = service()
                runCurrent()
                assertEquals(OutputBackendUiState(OutputBackend.DirectPcm), next.outputBackend.value)
                next.release()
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
