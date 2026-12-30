package com.sonora.playback

import android.content.Intent
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import com.sonora.core.audio.usb.UsbAudioRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class ButtonAction {
    PLAY, PAUSE, TOGGLE, STOP, NEXT, PREVIOUS, FORWARD, REWIND, LOUDER, QUIETER, TOGGLE_MUTE,
}

internal fun isVolumeKey(code: Int) = code == KeyEvent.KEYCODE_VOLUME_UP ||
    code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE

internal fun Intent.mediaKey(): KeyEvent? =
    IntentCompat.getParcelableExtra(this, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)

/** Consume even fixed-volume direct keys before Android can alter STREAM_MUSIC. */
internal fun dispatchUsbVolumeKey(event: KeyEvent): Boolean {
    if (!isVolumeKey(event.keyCode) || !UsbAudioRuntime.directActive.value) return false
    PlaybackRuntime.session.value?.buttons?.handle(event)
    return true
}

/** One owner for session/receiver/activity input. Ported from the UAC worktree. */
internal class PhysicalMediaButtons(
    private val scope: CoroutineScope,
    private val ownsVolume: () -> Boolean,
    private val perform: (ButtonAction) -> Unit,
) {
    private var pending: Job? = null
    private var clicks = 0
    private var lastCode = -1
    private var lastDevice = -1
    private var lastDown = 0L
    private var hookDevice = -1
    private var hookTime = 0L

    fun handle(event: KeyEvent): Boolean = key(event.keyCode, event.action, event.repeatCount,
        event.downTime, event.deviceId, event.isLongPress || event.isCanceled)

    fun key(code: Int, action: Int, repeat: Int, downTime: Long, device: Int, cancelled: Boolean = false): Boolean {
        val volume = isVolumeKey(code)
        if (volume && !ownsVolume()) return false
        val command = when (code) {
            KeyEvent.KEYCODE_HEADSETHOOK -> null
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> ButtonAction.TOGGLE
            KeyEvent.KEYCODE_MEDIA_PLAY -> ButtonAction.PLAY
            KeyEvent.KEYCODE_MEDIA_PAUSE -> ButtonAction.PAUSE
            KeyEvent.KEYCODE_MEDIA_STOP -> ButtonAction.STOP
            KeyEvent.KEYCODE_MEDIA_NEXT -> ButtonAction.NEXT
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> ButtonAction.PREVIOUS
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> ButtonAction.FORWARD
            KeyEvent.KEYCODE_MEDIA_REWIND -> ButtonAction.REWIND
            KeyEvent.KEYCODE_VOLUME_UP -> ButtonAction.LOUDER
            KeyEvent.KEYCODE_VOLUME_DOWN -> ButtonAction.QUIETER
            KeyEvent.KEYCODE_VOLUME_MUTE -> ButtonAction.TOGGLE_MUTE
            else -> return false
        }
        if (cancelled || repeat > 0) {
            if (command == null && device == hookDevice && downTime == hookTime) reset()
            return true
        }
        if (action != KeyEvent.ACTION_DOWN) return true
        if (downTime > 0 && downTime == lastDown && code == lastCode && device == lastDevice) return true
        lastDown = downTime
        lastCode = code
        lastDevice = device
        if (command != null) {
            if (!volume) reset()
            perform(command)
        } else {
            pending?.cancel()
            if (clicks > 0 && (device != hookDevice || downTime - hookTime >= WINDOW_MS)) finishClicks()
            hookDevice = device
            hookTime = downTime
            if (++clicks == 3) finishClicks()
            else pending = scope.launch { delay(WINDOW_MS); finishClicks() }
        }
        return true
    }

    private fun finishClicks() {
        val count = clicks
        pending = null
        clicks = 0
        when (count) {
            1 -> perform(ButtonAction.TOGGLE)
            2 -> perform(ButtonAction.NEXT)
            3 -> perform(ButtonAction.PREVIOUS)
        }
    }

    fun reset() { pending?.cancel(); pending = null; clicks = 0 }

    companion object { const val WINDOW_MS = 380L }
}
