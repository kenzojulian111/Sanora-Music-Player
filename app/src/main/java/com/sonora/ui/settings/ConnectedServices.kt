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

class SessionAccess : NotificationListenerService()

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
    val access = remember(context) { ComponentName(context, SessionAccess::class.java) }
    val manager = context.getSystemService(MediaSessionManager::class.java)
    val notifications = context.getSystemService(NotificationManager::class.java)
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var granted by remember { mutableStateOf(false) }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val target = selected
    LifecycleResumeEffect(target) {
        var listening = false
        fun update(sessions: List<MediaController>?) {
            controller = sessions?.firstOrNull { it.packageName == target }
        }
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { update(it) }
        granted = if (android.os.Build.VERSION.SDK_INT >= 27) notifications.isNotificationListenerAccessGranted(access)
            else context.packageName in androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context)
        if (granted && target in providers) try {
            manager.addOnActiveSessionsChangedListener(listener, access)
            listening = true
            update(manager.getActiveSessions(access))
        } catch (_: SecurityException) {
            granted = false
        }
        onPauseOrDispose {
            if (listening) runCatching { manager.removeOnActiveSessionsChangedListener(listener) }
            controller = null
        }
    }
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
            if (open != null && granted) TextButton({ selected = if (target == pkg) null else pkg }) {
                Text(if (target == pkg) "Disconnect" else "Connect")
            }
        }
        ProviderAccount(pkg, name, open != null, { selected = it }, target == REMOTE)
        } } }
    }
    if (target == REMOTE) SpotifyPlayer(theme)
    HorizontalDivider(color = Color.White.copy(alpha = .08f))
    Text("MediaSession Companion", style = MaterialTheme.typography.titleMedium)
    Text("Android notification access allows reading notifications. SONORA only uses the selected app's media details and controls while this panel is visible. Session metadata is not saved.", style = MaterialTheme.typography.bodySmall)
    OutlinedButton({ launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, Modifier.fillMaxWidth()) {
        Text(if (granted) "Manage or revoke access" else "Enable notification access")
    }
    error?.let { Text(it) }
    if (granted && target != null && target in providers) {
        val active = controller?.takeIf { it.packageName == target }
        val name = providers.getValue(target)
        if (active == null) Text("No active session. Start playback in $name.")
        else key(active.sessionToken) {
            Text("Connected · $name", style = MaterialTheme.typography.titleMedium)
            RemotePlayer(active, name, theme)
        }
    }
}

@Composable
internal fun RemotePlayer(session: MediaController, name: String, theme: PlayerTheme) {
    var meta by remember { mutableStateOf(session.metadata) }
    var state by remember { mutableStateOf(session.playbackState) }
    var ended by remember { mutableStateOf(false) }
    DisposableEffect(session) {
        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) { meta = metadata }
            override fun onPlaybackStateChanged(value: PlaybackState?) { state = value }
            override fun onSessionDestroyed() { ended = true; state = null; meta = null }
        }
        runCatching {
            session.registerCallback(callback)
            meta = session.metadata
            state = session.playbackState
        }.onFailure { ended = true }
        onDispose { runCatching { session.unregisterCallback(callback) } }
    }
    val playing = state?.state == PlaybackState.STATE_PLAYING
    val description = meta?.description
    if (ended) { Text("Session ended. Open $name to reconnect."); return }
    val controls = session.transportControls
    val actions = state?.actions ?: 0L
    fun supports(mask: Long) = actions and mask != 0L
    val toggle = if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
    ExternalNowPlaying(name, theme, description?.title?.toString(), description?.subtitle?.toString(), description?.iconBitmap,
        playing, meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0, state?.position ?: -1,
        controls::skipToPrevious.takeIf { supports(PlaybackState.ACTION_SKIP_TO_PREVIOUS) },
        (if (playing) controls::pause else controls::play).takeIf { supports(toggle or PlaybackState.ACTION_PLAY_PAUSE) },
        controls::skipToNext.takeIf { supports(PlaybackState.ACTION_SKIP_TO_NEXT) },
        controls::seekTo.takeIf { supports(PlaybackState.ACTION_SEEK_TO) })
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
