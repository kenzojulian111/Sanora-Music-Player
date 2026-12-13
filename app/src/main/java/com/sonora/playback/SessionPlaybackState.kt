package com.sonora.playback

import androidx.media3.common.Player
import com.sonora.core.audio.EngineState

/** Loading must never accompany IDLE/ENDED, including during a suspended engine handoff. */
internal fun sessionPlaybackState(hasItems: Boolean, prepared: Boolean, opening: Boolean, engine: EngineState, hasError: Boolean): Int = when {
    !hasItems -> Player.STATE_IDLE
    opening -> Player.STATE_BUFFERING
    hasError || engine == EngineState.Error || !prepared || engine == EngineState.Idle -> Player.STATE_IDLE
    engine == EngineState.Stopped -> Player.STATE_ENDED
    else -> Player.STATE_READY
}
