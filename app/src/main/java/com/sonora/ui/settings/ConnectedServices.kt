package com.sonora.ui.settings

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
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
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sonora.player.PlayerTheme
import com.sonora.ui.CoverBitmap
import com.sonora.ui.Symbol
import com.sonora.ui.SymbolButton
import com.sonora.ui.nowplaying.VinylDeck

// (No NotificationListenerService: declaring one makes Play Protect
// hard-block sideload installs as a sensitive-data risk.)

internal const val REMOTE = "spotify-remote"
private val providers = mapOf(
    "com.qobuz.music" to "Qobuz",
    "com.spotify.music" to "Spotify",
    "com.google.android.apps.youtube.music" to "YouTube Music",
    "com.apple.android.music" to "Apple Music",
)

@Composable
internal fun ConnectedServices(theme: PlayerTheme) {
    val context = LocalContext.current
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val target = selected
    fun launch(intent: Intent) {
        error = runCatching { context.startActivity(intent) }.exceptionOrNull()?.let { "Unable to open this app on your device." }
    }
    for ((pkg, name) in providers) {
        val open = context.packageManager.getLaunchIntentForPackage(pkg)
        val engineLabel = when (pkg) {
            "com.qobuz.music" -> "Plays in SONORA · Native FLAC engine"
            "com.google.android.apps.youtube.music" -> "Plays in SONORA · YouTube Music streaming"
            "com.spotify.music" -> "External app · App Remote controls"
            else -> "External app only"
        } + if (open == null) " · Not installed" else ""
        key(pkg) {
        OutlinedCard { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val tileColor = when (pkg) {
                "com.qobuz.music" -> Color(0xFF2E4A6B)
                "com.google.android.apps.youtube.music" -> Color(0xFF8A2A32)
                "com.spotify.music" -> Color(0xFF1E5B3A)
                else -> MaterialTheme.colorScheme.primaryContainer
            }
            Surface(shape = RoundedCornerShape(12.dp), color = tileColor, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Text(name.take(1), style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Color.White)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(engineLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Never bounce the user out to a store listing: Qobuz and
            // YouTube Music connect in-app below, and the external apps
            // are simply not needed for SONORA playback.
            if (open != null) TextButton({ launch(open) }) { Text("Open app") }

        }
        ProviderAccount(pkg, name, open != null, { selected = it }, target == REMOTE)
        } } }
    }
    if (target == REMOTE) SpotifyPlayer(theme)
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
