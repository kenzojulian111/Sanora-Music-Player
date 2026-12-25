@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.sonora

import androidx.media3.common.MediaItem
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.playback.EngineCoordinator
import com.sonora.playback.SonoraSessionPlayer
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SessionShuffleTest {
    @Test fun shuffleChangesTheRealQueueWhileTheSourceIsStillOpening() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withContext(Dispatchers.Main.immediate) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val probing = CompletableDeferred<Unit>()
            // Hold the real open path before it can acquire the output or start a decoder.
            val coordinator = EngineCoordinator(context, scope, flacProbe = {
                probing.complete(Unit)
                awaitCancellation()
            })
            val player = SonoraSessionPlayer(coordinator, scope, requestFocus = { false })
            try {
                val items = (1..3).map { MediaItem.fromUri("file:///test-session-$it.flac") }
                player.setMediaItems(items)
                withTimeout(3_000) { probing.await() }
                val original = player.queueState.value
                assertEquals(items, original.items)
                player.toggleShuffle()
                val shuffled = player.queueState.value
                assertTrue(shuffled.shuffleEnabled)
                assertEquals(listOf(items[0], items[2], items[1]), shuffled.items)
                assertEquals(original.entryKeys[0], shuffled.entryKeys[shuffled.index])
                player.toggleShuffle()
                assertEquals(original, player.queueState.value)
            } finally {
                coordinator.cancelPendingOpen()
                player.release()
                scope.cancel()
            }
        }
    }
}
