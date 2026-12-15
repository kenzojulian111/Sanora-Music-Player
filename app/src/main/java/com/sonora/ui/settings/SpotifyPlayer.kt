package com.sonora.ui.settings

import android.graphics.Bitmap
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.sonora.BuildConfig
import com.sonora.player.PlayerTheme
import com.spotify.android.appremote.api.*
import com.spotify.protocol.client.Subscription
import com.spotify.protocol.types.PlayerState

@Composable
internal fun SpotifyPlayer(theme: PlayerTheme) {
    val context = LocalContext.current
    var remote by remember { mutableStateOf<SpotifyAppRemote?>(null) }
    var state by remember { mutableStateOf<PlayerState?>(null) }
    var failed by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        var active = true
        var subscription: Subscription<PlayerState>? = null
        val params = ConnectionParams.Builder(BuildConfig.SPOTIFY_CLIENT_ID).setRedirectUri(redirect).showAuthView(true).build()
        val listener = object : Connector.ConnectionListener {
            override fun onConnected(connection: SpotifyAppRemote) {
                if (!active) { SpotifyAppRemote.disconnect(connection); return }
                remote = connection
                subscription = connection.playerApi.subscribeToPlayerState().apply {
                    setEventCallback { if (active) { state = it; rejected = false } }
                    setErrorCallback { failed = true }
                }
            }
            override fun onFailure(error: Throwable) { failed = true }
        }
        runCatching { SpotifyAppRemote.connect(context, params, listener) }.onFailure { failed = true }
        onDispose {
            active = false
            runCatching { subscription?.cancel() }
            remote?.let { runCatching { SpotifyAppRemote.disconnect(it) } }
        }
    }
    val player = remote?.playerApi
    val now = state
    val track = now?.track
    if (failed) Text("Spotify unavailable. Check sign-in and permissions, close App Remote and reconnect.")
    else if (player == null || now == null) Text("Connecting to Spotify…")
    else if (track == null) Text("Start a track in Spotify.")
    else {
        var art by remember(track.uri) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(track.uri) { track.imageUri?.let { remote?.imagesApi?.getImage(it)?.setResultCallback { art = it } } }
        val allowed = now.playbackRestrictions
        ExternalNowPlaying("Spotify", theme, track.name, track.artist?.name, art, !now.isPaused, track.duration, now.playbackPosition,
            if (allowed?.canSkipPrev == true) ({ player.skipPrevious().setErrorCallback { rejected = true } }) else null,
            { (if (now.isPaused) player.resume() else player.pause()).setErrorCallback { rejected = true } },
            if (allowed?.canSkipNext == true) ({ player.skipNext().setErrorCallback { rejected = true } }) else null,
            if (allowed?.canSeek == true) ({ ms -> player.seekTo(ms).setErrorCallback { rejected = true } }) else null)
        if (rejected) Text("Spotify declined this command. Check playback in the app.")
    }
}
