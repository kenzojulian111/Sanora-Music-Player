package com.sonora.playback

import android.media.AudioManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/** The main looper owns the request and listener. Queued callbacks from an old request are inert. */
internal class PlaybackFocusLease(
    private val request: (listener: (Int) -> Unit) -> (() -> Unit)?,
    private val directUsb: () -> Boolean,
    private val suppress: (Boolean) -> Unit,
    private val pause: () -> Unit,
) {
    private var generation = 0L
    private var release: (() -> Unit)? = null
    private var suspended = false
    var listener: ((Int) -> Unit)? = null
        private set

    fun acquire(): Boolean {
        if (release != null) return true
        val lease = ++generation
        val callback: (Int) -> Unit = { change ->
            if (lease == generation && release != null) onChange(change)
        }
        release = request(callback) ?: return false
        listener = callback
        return true
    }

    fun abandon() {
        ++generation
        val previous = release
        release = null
        listener = null
        suspended = false
        previous?.invoke()
    }

    private fun onChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> interrupt()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // USB has no Android ducking stage. Reopening a USB lease requires deliberate Play.
                if (directUsb()) interrupt()
                else if (!suspended) {
                    suspended = true
                    suppress(true)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> if (suspended) {
                if (directUsb()) interrupt()
                else {
                    suspended = false
                    suppress(false)
                }
            }
        }
    }

    private fun interrupt() {
        abandon()
        pause()
    }
}

/** Positive target = granted attachment. Negative target = reserved, pending permission/probe. */
internal fun requiresUsbPause(previous: Long?, current: Long?, switchedOff: Boolean, pauseOnDetach: Boolean): Boolean {
    if (previous == null || previous == current || switchedOff) return false
    if (current == null) return pauseOnDetach || previous < 0
    // Only a grant for the very same physical attachment may fulfill a pending handover.
    return previous > 0 || -previous != current
}

/** Retain an existing wake lease through the short USB fade/drain only. Never acquire for idle USB. */
internal suspend fun retainPlaybackWake(
    playing: Flow<Boolean>,
    usbBusy: Flow<Boolean>,
    acquire: (Long) -> Unit,
    releaseIfHeld: () -> Unit,
) {
    var acquired = false
    try {
        playing.collectLatest { active ->
            if (active) {
                while (currentCoroutineContext().isActive) {
                    acquire(30 * 60_000L)
                    acquired = true
                    delay(25 * 60_000L)
                }
            } else if (acquired) {
                withTimeoutOrNull(2_000) { usbBusy.first { !it } }
                releaseIfHeld()
                acquired = false
            }
        }
    } finally {
        if (acquired) releaseIfHeld()
    }
}
