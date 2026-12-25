package com.sonora.ui.nowplaying

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** A visible keyguard activity may be STARTED without ever receiving focus. */
@Composable
internal fun rememberPlaybackVisible(): Boolean {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    fun visible() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && power?.isInteractive == true
    var active by remember(lifecycle, power) { mutableStateOf(visible()) }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, _ -> active = visible() }
        val screen = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                active = intent.action != Intent.ACTION_SCREEN_OFF && visible()
            }
        }
        ContextCompat.registerReceiver(context, screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        lifecycle.addObserver(observer)
        active = visible()
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(screen)
        }
    }
    return active
}
