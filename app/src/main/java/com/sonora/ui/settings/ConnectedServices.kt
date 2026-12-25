package com.sonora.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sonora.BuildConfig
import com.sonora.player.PlayerTheme
import com.sonora.ui.CoverBitmap
import com.sonora.ui.Symbol
import com.sonora.ui.SymbolButton
import com.sonora.ui.nowplaying.VinylDeck

internal const val REMOTE = "spotify-remote"
internal val spotifyConfigured: Boolean
    get() = BuildConfig.SPOTIFY_CLIENT_ID.isNotBlank() && BuildConfig.SPOTIFY_REDIRECT_HOST.isNotBlank()

@Composable
internal fun ConnectedServices(
    theme: PlayerTheme, profileName: String = "", profileAvatar: String? = null,
    profileHandle: String? = null, onProfile: (() -> Unit)? = null,
) {
    YtmAccountSettings(profileName, profileAvatar, profileHandle, onProfile)
    SettingsCard("QOBUZ", "Sign in with your own API configuration to play FLAC in SONORA.") {
        QobuzAccount()
    }
    if (spotifyConfigured) {
        val context = LocalContext.current
        var installed by remember { mutableStateOf(false) }
        var remote by rememberSaveable { mutableStateOf(false) }
        LifecycleResumeEffect(context) {
            installed = context.packageManager.getLaunchIntentForPackage(SPOTIFY) != null
            if (!installed) remote = false
            onPauseOrDispose { }
        }
        SettingsCard("SPOTIFY", if (installed) "App Remote controls playback in the Spotify app."
            else "Connect your account. App Remote also requires the Spotify app on this device.") {
            ProviderAccount(SPOTIFY, "Spotify", installed, { remote = it == REMOTE }, remote)
            if (remote && installed) SpotifyPlayer(theme)
        }
    }
}

@Composable
internal fun ExternalNowPlaying(name: String, theme: PlayerTheme, title: String?, artist: String?, art: android.graphics.Bitmap?,
    playing: Boolean, duration: Long, position: Long, previous: (() -> Unit)?, toggle: (() -> Unit)?, next: (() -> Unit)?, seek: ((Long) -> Unit)?) {
    var vinyl by rememberSaveable { mutableStateOf(theme != PlayerTheme.Poster) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Now Playing · External app / $name", Modifier.weight(1f))
        TextButton({ vinyl = !vinyl }) { Text(if (vinyl) "Show poster" else "Show vinyl") }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
        if (vinyl) VinylDeck(art, playing, Modifier.fillMaxSize().padding(bottom = 54.dp))
        else CoverBitmap(art, Modifier.fillMaxSize(), 16.dp)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(
            Brush.verticalGradient(listOf(Color.Transparent, Color.Black)), RoundedCornerShape(16.dp)).padding(12.dp)) {
            Text(title ?: "Title unavailable", maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
            Text(artist.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
        }
    }
    var failed by remember(title) { mutableStateOf(false) }
    fun execute(action: (() -> Unit)?) { failed = runCatching { action?.invoke() }.isFailure }
    if (duration > 0 && position >= 0) {
        var drag by remember(title) { mutableStateOf<Float?>(null) }
        Slider(drag ?: (position.toFloat() / duration).coerceIn(0f, 1f), { drag = it }, enabled = seek != null,
            onValueChangeFinished = {
                drag?.let { execute { seek?.invoke((it.toDouble() * duration).toLong()) } }
                drag = null
            })
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        SymbolButton(Symbol.Previous, "Previous in $name", { execute(previous) }, previous != null)
        SymbolButton(if (playing) Symbol.Pause else Symbol.Play, if (playing) "Pause $name" else "Play $name",
            { execute(toggle) }, toggle != null)
        SymbolButton(Symbol.Next, "Next in $name", { execute(next) }, next != null)
    }
    if (failed) Text("Control unavailable. Open $name to reconnect.")
    Text("$name determines which controls are available.", style = MaterialTheme.typography.bodySmall)
}
