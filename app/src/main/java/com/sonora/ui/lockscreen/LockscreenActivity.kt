package com.sonora.ui.lockscreen

import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.sonora.data.LyricsOverrideStore
import com.sonora.data.effectiveLyricsPositionMs
import com.sonora.data.prepareLyrics
import com.sonora.data.timedLine
import com.sonora.data.Track
import com.sonora.data.loadLyricsAuto
import com.sonora.data.loadLyrics
import com.sonora.data.lyricOrigin
import com.sonora.data.LyricsTiming
import com.sonora.data.LyricsSource
import com.sonora.playback.PlaybackConnection
import com.sonora.ui.rememberCoverBitmap
import com.sonora.ui.profile.readCustomProfileName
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

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean =
        com.sonora.playback.dispatchUsbVolumeKey(event) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean =
        com.sonora.playback.dispatchUsbVolumeKey(event) || super.onKeyUp(keyCode, event)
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
        val preferences = getSharedPreferences("sonora_playback_settings", MODE_PRIVATE)
        systemScaleObserver = SonoraAppMotion.followSystemScale(this)
        SonoraAppMotion.speed = preferences.getFloat("animationSpeed", 1f)
        connection = PlaybackConnection(this)
        setContent {
            DisposableEffect(Unit) {
                androidx.core.content.ContextCompat.registerReceiver(this@LockscreenActivity, userPresent,
                    android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT),
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
                onDispose { unregisterReceiver(userPresent) }
            }
            val playbackState = connection.state.collectAsStateWithLifecycle()
            // Keep Media3's isPlaying updates immediate, but let only seek and
            // lyric leaves observe the ten position ticks per second.
            val playback by remember(playbackState) {
                derivedStateOf(structuralEqualityPolicy()) { playbackState.value.copy(positionMs = 0L) }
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
            val store = remember { LyricsOverrideStore(applicationContext) }
            val selection by key(playback.currentId) {
                produceState<LockLyrics?>(null, track) {
                    // Avoid displaying the last track or embedded lyrics while a manual/none selection loads.
                    val current = track?.takeIf { it.id == playback.currentId } ?: return@produceState
                    value = withContext(Dispatchers.IO) {
                        val dao = LibraryDatabase.get(applicationContext).library()
                        val prefs = getSharedPreferences("lyrics", MODE_PRIVATE)
                        try {
                            val override = dao.prepareLyrics(store, current)
                            val loaded = override ?: run {
                                val saved = prefs.getString(current.id, null)
                                val selected = LyricsSource.entries.find { it.id == saved }
                                if (selected != null && selected.id in dao.cachedProviderIds(current.id)) {
                                    dao.loadLyrics(current, selected, store = store)
                                } else dao.loadLyricsAuto(current, store = store)
                            }
                            if (loaded.lines.none { it.text.isNotBlank() }) return@withContext null
                            val timing = LyricsTiming.read(prefs, loaded.source.id + ":" + current.id)
                            val offset = store.offsetMs(current.id, timing.delayMs.toLong())
                            val origin = if (override != null) 0L else current.lyricOrigin(loaded.source)
                            val lines = timing.copy(delayMs = 0).applyTo(loaded.lines, origin)
                            LockLyrics(loaded.copy(lines = lines).toLrc(), offset)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null // An unreadable override must not cause an automatic replacement.
                        }
                    }
                }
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
            // Only DISC uses position for lyrics; other themes use it for their seekbar.
            val offsetMs = if (theme == LockscreenTheme.DISC) selection?.offsetMs ?: 0L else 0L
            val liked = if (theme == LockscreenTheme.DISC) {
                val favorites by remember { LibraryDatabase.get(applicationContext).library().observeFavorites() }
                    .collectAsStateWithLifecycle(emptyList())
                playback.currentId in favorites
            } else false
            val archiveName = remember {
                getSharedPreferences("sonora_local_profile", MODE_PRIVATE)
                    .readCustomProfileName() ?: "SONORA"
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
                    positionMs = { effectiveLyricsPositionMs(playbackState.value.positionMs, offsetMs) },
                    onToggle = connection::toggle,
                    onNext = connection::next,
                    onPrevious = connection::previous,
                    onSeek = { connection.seek((it + offsetMs).coerceAtLeast(0L)) },
                    onRepeat = connection::repeat,
                    onShuffle = connection::shuffle,
                    liked = liked,
                    onFavorite = connection::favorite,
                    lyrics = selection?.lrc,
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
        if (::connection.isInitialized) connection.close()
        super.onDestroy()
    }
}

private data class LockLyrics(val lrc: String, val offsetMs: Long)

/** Preserve millisecond precision and word marks when timing is adjusted. */
private fun com.sonora.data.OfflineLyrics.toLrc(): String = lines.joinToString("\n") { line ->
    if (line.timeMs < 0) line.text else timedLine(line.timeMs, buildString {
        var cursor = 0
        for (mark in line.marks) {
            val index = mark.offset.coerceIn(cursor, line.text.length)
            append(line.text, cursor, index)
            val ms = mark.timeMs
            append(String.format(java.util.Locale.ROOT, "<%02d:%02d.%03d>", ms / 60000, ms / 1000 % 60, ms % 1000))
            cursor = index
        }
        append(line.text, cursor, line.text.length)
    })
}
