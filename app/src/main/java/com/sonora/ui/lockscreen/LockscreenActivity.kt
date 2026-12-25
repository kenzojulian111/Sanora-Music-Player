package com.sonora.ui.lockscreen

import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import com.sonora.playback.dispatchUsbVolumeKey
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.data.LibraryDatabase
import com.sonora.data.Track
import com.sonora.data.loadLyricsAuto
import com.sonora.data.loadLyrics
import com.sonora.data.lyricOrigin
import com.sonora.data.LyricsTiming
import com.sonora.data.LyricsSource
import com.sonora.playback.PlaybackConnection
import com.sonora.ui.rememberCoverBitmap
import com.sonora.ui.theme.SonoraAppMotion
import com.sonora.ui.theme.SonoraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val LOCK_ART_SIZE = 512

// A session can carry externally supplied artwork, not just SONORA's 512px JPEG.
// Check its dimensions before allocating pixels for the fallback.
private fun decodeSessionArtwork(bytes: ByteArray): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    val edge = maxOf(options.outWidth, options.outHeight)
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (edge > LOCK_ART_SIZE.toLong() * options.inSampleSize) options.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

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
    private var systemScaleObserver: android.database.ContentObserver? = null
    // The user may unlock with fingerprint/pattern instead of our gesture:
    // the overlay must not stay on top of an unlocked device.
    private val userPresent = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            if (intent?.action == android.content.Intent.ACTION_USER_PRESENT) finish()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        dispatchUsbVolumeKey(event) || super.dispatchKeyEvent(event)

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
        systemScaleObserver = SonoraAppMotion.followSystemScale(this)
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
            val embedded = rememberCoverBitmap(track?.takeIf { it.id == playback.currentId }, LOCK_ART_SIZE)
            // track.lyrics is only filled for library rows. Streamed tracks
            // (YouTube Music, addons, Drive) have none, so the lockscreen asks
            // the same auto loader Now Playing uses: embedded first, then the
            // provider order. Results are cached in the lyrics table.
            val lyrics by produceState<String?>(initialValue = track?.lyrics, track?.id) {
                val current = track ?: return@produceState
                value = current.lyrics
                val dao = LibraryDatabase.get(applicationContext).library()
                val lrc = withContext(Dispatchers.IO) {
                    val prefs = getSharedPreferences("lyrics", MODE_PRIVATE)
                    val selected = LyricsSource.entries.find { it.id == prefs.getString(current.id, null) }
                    runCatching {
                        val loaded = selected?.let { dao.loadLyrics(current, it) } ?: dao.loadLyricsAuto(current)
                        val timing = LyricsTiming.read(prefs, loaded.source.id + ":" + current.id)
                        loaded.copy(lines = timing.applyTo(loaded.lines, current.lyricOrigin(loaded.source)))
                    }.getOrNull()?.takeIf { result -> result.lines.any { it.text.isNotBlank() } }?.toLrc()
                } ?: return@produceState
                value = lrc
            }
            // Restart when artwork finishes loading as well as when the track
            // changes. Otherwise the session's previous notification artwork
            // can win the race and remain on the lockscreen for the whole song.
            val cover by produceState<Bitmap?>(embedded, playback.currentId, embedded) {
                value = embedded
                if (embedded != null || playback.currentId == null) return@produceState
                // The service publishes the notification artwork on the
                // session. Give the local cache a chance to finish first.
                kotlinx.coroutines.delay(100)
                repeat(12) {
                    val bytes = connection.artworkData()
                    if (bytes != null) {
                        value = withContext(Dispatchers.Default) {
                            decodeSessionArtwork(bytes)
                        }
                        return@produceState
                    }
                    kotlinx.coroutines.delay(250)
                }
            }
            var theme by remember { mutableStateOf(LockscreenThemeStore.load(this@LockscreenActivity)) }
            val liked = if (theme == LockscreenTheme.DISC) {
                val favorites by remember { LibraryDatabase.get(applicationContext).library().observeFavorites() }
                    .collectAsStateWithLifecycle(emptyList())
                playback.currentId in favorites
            } else false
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
                    liked = liked,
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
        systemScaleObserver?.let(contentResolver::unregisterContentObserver)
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
