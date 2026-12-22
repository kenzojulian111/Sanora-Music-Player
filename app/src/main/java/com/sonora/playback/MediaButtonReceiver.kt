package com.sonora.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.view.KeyEvent

/** Receives physical media button events (headset hook / DAP buttons / external DAC
 *  remotes) and forwards them to PlaybackService so they control playback.
 *
 *  DOWN events only: forwarding the matching UP event as well used to toggle
 *  play/pause twice (net no-op) and skip two tracks on NEXT. No activity is
 *  launched from the receiver: background activity starts are blocked on
 *  Android 10+ and yanking the UI forward destroys lockscreen listening.
 *  The foreground-service start is guarded because API 31+ can refuse
 *  background FGS starts; when a session is already active the system routes
 *  buttons there and this receiver is only the cold-start wake path. */
class MediaButtonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return
        val event = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
        } ?: return
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return
        val cmd = Intent(context, PlaybackService::class.java).apply {
            action = ACTION_MEDIA_BUTTON
            putExtra(EXTRA_KEY_CODE, event.keyCode)
            setPackage(context.packageName)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(cmd)
            } else {
                context.startService(cmd)
            }
        } catch (error: Exception) {
            // Background FGS restrictions (API 31+) or a stopping service:
            // never crash a broadcast receiver over a button press.
            Log.w(TAG, "media button forward failed code=${event.keyCode}", error)
        }
    }

    companion object {
        const val TAG = "MediaButtonReceiver"
        const val ACTION_MEDIA_BUTTON = "com.sonora.MEDIA_BUTTON"
        const val EXTRA_KEY_CODE = "keyCode"
    }
}
