package com.sonora.ui.lockscreen

import android.app.KeyguardManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.data.LibraryDatabase
import com.sonora.data.Track
import com.sonora.data.loadLyricsAuto
import com.sonora.playback.PlaybackConnection
import com.sonora.ui.rememberCoverBitmap
import com.sonora.ui.theme.SonoraAppMotion
import com.sonora.ui.theme.SonoraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Full-screen player shown over the system keyguard.
 *
 * Opened from the SONORA Lockscreen quick-settings tile. The palette follows
 * the chosen lockscreen theme (artwork by default); swiping up asks the
 * keyguard to dismiss.
 */
class LockscreenActivity : ComponentActivity() {
    private lateinit var connection: PlaybackConnection
    private lateinit var keyguard: KeyguardManager
    // The user may unlock with fingerprint/pattern instead of our gesture:
    // the overlay must not stay on top of an unlocked device.
    private val userPresent = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            if (intent?.action == android.content.Intent.ACTION_USER_PRESENT) finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        keyguard = getSystemService(KeyguardManager::class.java)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        volumeControlStream = AudioManager.STREAM_MUSIC
        androidx.core.content.ContextCompat.registerReceiver(this, userPresent,
            android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        val preferences = getSharedPreferences("sonora_playback_settings", MODE_PRIVATE)
        SonoraAppMotion.speed = preferences.getFloat("animationSpeed", 1f)
        connection = PlaybackConnection(this)
        setContent {
            val playbackState = connection.state.collectAsStateWithLifecycle()
            // Position ticks are read only by the seek row, so the rest of the
            // lockscreen does not recompose ten times a second.
            val playback by remember(playbackState) {
                derivedStateOf { playbackState.value.copy(positionMs = 0L) }
            }
            val position by remember(playbackState) {
                derivedStateOf { playbackState.value.positionMs }
            }
            val owner = LocalLifecycleOwner.current
            LaunchedEffect(connection, owner) { connection.observeProgress(owner.lifecycle) }
            val track by produceState(
                initialValue = playback.queue.firstOrNull { it.id == playback.currentId },
                playback.currentId,
            ) {
                val id = playback.currentId
                val queueTrack = playback.queue.firstOrNull { it.id == id }
                    ?: id?.let {
                        Track(it, "", playback.title, playback.artist, playback.album, playback.durationMs,
                            null, playback.artworkUri)
                    }
                value = if (id == null || queueTrack?.pictureOffset != null || queueTrack?.artworkUri != null) {
                    queueTrack
                } else {
                    // The queue entry only carries MediaItem metadata; local
                    // FLAC artwork lives in the library row (same lookup the
                    // playback notification uses).
                    withContext(Dispatchers.IO) {
                        runCatching { LibraryDatabase.get(applicationContext).library().trackById(id)?.track() }
                            .getOrNull() ?: queueTrack
                    }
                }
            }
            val embedded = rememberCoverBitmap(track, 720)
            // track.lyrics is only filled for library rows. Streamed tracks
            // (YouTube Music, addons, Drive) have none, so the lockscreen asks
            // the same auto loader Now Playing uses: embedded first, then the
            // provider order. Results are cached in the lyrics table.
            val lyrics by produceState<String?>(initialValue = track?.lyrics, track?.id) {
                val current = track ?: return@produceState
                value = current.lyrics
                val dao = LibraryDatabase.get(applicationContext).library()
                val loaded = withContext(Dispatchers.IO) {
                    runCatching { dao.loadLyricsAuto(current) }.getOrNull()
                } ?: return@produceState
                if (loaded.lines.any { it.text.isNotBlank() }) value = loaded.toLrc()
            }
            // Restart when artwork finishes loading as well as when the track
            // changes. Otherwise the session's previous notification artwork
            // can win the race and remain on the lockscreen for the whole song.
            val cover by produceState<android.graphics.Bitmap?>(embedded, playback.currentId, embedded) {
                value = embedded
                if (embedded != null || playback.currentId == null) return@produceState
                // The service publishes the notification artwork on the
                // session; use it when the queue entry carried no artwork.
                repeat(12) {
                    val bytes = withContext(Dispatchers.Main) { connection.artworkData() }
                    if (bytes != null) {
                        value = withContext(Dispatchers.Default) {
                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }
                        return@produceState
                    }
                    kotlinx.coroutines.delay(250)
                }
            }
            var theme by remember { mutableStateOf(LockscreenThemeStore.load(this@LockscreenActivity)) }
            val archiveName = remember {
                getSharedPreferences("sonora_local_profile", MODE_PRIVATE)
                    .getString("displayName", null)
                    ?.takeIf { it.isNotBlank() && it != "null" } ?: "SONORA"
            }
            SonoraTheme(
                reducedEffects = preferences.getBoolean("reducedEffects", false) ||
                    preferences.getString("renderProfile", "Balanced") == "Performance",
                pureAmoled = preferences.getBoolean("pureAmoled", false),
                renderProfile = preferences.getString("renderProfile", "Balanced") ?: "Balanced",
            ) {
                LockscreenScreen(
                    playback = playback,
                    cover = cover,
                    theme = theme,
                    onTheme = { picked ->
                        theme = picked
                        LockscreenThemeStore.save(this@LockscreenActivity, picked)
                    },
                    positionMs = { position },
                    onToggle = connection::toggle,
                    onNext = connection::next,
                    onPrevious = connection::previous,
                    onSeek = connection::seek,
                    onRepeat = connection::repeat,
                    onShuffle = connection::shuffle,
                    onFavorite = connection::favorite,
                    lyrics = lyrics,
                    archiveName = archiveName,
                    onUnlock = {
                        // Let the system bouncer decide, and finish only once the
                        // keyguard is really gone (USER_PRESENT covers unlocks
                        // started outside the app, e.g. fingerprint).
                        keyguard.requestDismissKeyguard(
                            this@LockscreenActivity,
                            object : KeyguardManager.KeyguardDismissCallback() {
                                override fun onDismissSucceeded() { finish() }
                            },
                        )
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(userPresent) }
        if (::connection.isInitialized) connection.close()
        super.onDestroy()
    }
}

/** The loaded lines back as LRC, the format the lockscreen lyric views parse. */
private fun com.sonora.data.OfflineLyrics.toLrc(): String = lines.joinToString("\n") { line ->
    if (line.timeMs < 0) line.text else {
        val minutes = line.timeMs / 60_000
        val seconds = (line.timeMs % 60_000) / 1000
        val hundredths = (line.timeMs % 1000) / 10
        "[%02d:%02d.%02d]%s".format(minutes, seconds, hundredths, line.text)
    }
}
