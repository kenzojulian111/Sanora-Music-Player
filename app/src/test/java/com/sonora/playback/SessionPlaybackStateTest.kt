package com.sonora.playback

import androidx.media3.common.Player
import com.sonora.core.audio.EngineState
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionPlaybackStateTest {
    @Test fun firstOpenBuffersBeforePrepared() {
        assertEquals(Player.STATE_BUFFERING, sessionPlaybackState(true, false, true, EngineState.Prepared, false))
    }

    @Test fun retryHidesPreviousErrorWhileOpening() {
        assertEquals(Player.STATE_BUFFERING, sessionPlaybackState(true, false, true, EngineState.Error, true))
        assertEquals(Player.STATE_IDLE, sessionPlaybackState(true, true, false, EngineState.Playing, true))
    }

    @Test fun emptyStoppedAndFailedStatesDoNotLoad() {
        assertEquals(Player.STATE_IDLE, sessionPlaybackState(false, false, true, EngineState.Idle, false))
        assertEquals(Player.STATE_ENDED, sessionPlaybackState(true, true, false, EngineState.Stopped, false))
        assertEquals(Player.STATE_IDLE, sessionPlaybackState(true, false, false, EngineState.Error, true))
        for (engine in listOf(EngineState.Prepared, EngineState.Playing, EngineState.Paused, EngineState.Draining)) {
            assertEquals(Player.STATE_READY, sessionPlaybackState(true, true, false, engine, false))
        }
    }
}
