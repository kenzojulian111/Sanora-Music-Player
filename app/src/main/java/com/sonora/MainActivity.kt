package com.sonora

import androidx.compose.ui.res.stringResource
import com.sonora.R
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import android.database.ContentObserver
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import com.sonora.player.PlayerViewModel
import com.sonora.ui.SonoraAppScaffold
import com.sonora.ui.theme.SonoraAppMotion
import com.sonora.ui.theme.SonoraTheme
import com.sonora.ui.theme.SonoraRenderQualityMonitor
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object { const val ACTION_OPEN_NOW_PLAYING = "com.sonora.action.OPEN_NOW_PLAYING" }
    private var openNowPlayingRequest by mutableIntStateOf(0)
    private var systemScaleObserver: ContentObserver? = null
    private lateinit var usbAudio: com.sonora.core.audio.usb.UsbAudioRouteManager
    private var usbJob: Job? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == ACTION_OPEN_NOW_PLAYING) openNowPlayingRequest++
        SonoraRenderQualityMonitor.attach(window)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        volumeControlStream=android.media.AudioManager.STREAM_MUSIC
        // USB DAC discovery lives with the visible UI (permission dialogs need
        // a foreground activity); the service path keeps using Android's USB
        // audio routing until the native USB output phases land.
        usbAudio = com.sonora.core.audio.usb.UsbAudioRouteManager(this).also { it.start() }
        com.sonora.playback.PlaybackRuntime.usbRouteManager = usbAudio
        com.sonora.core.audio.usb.UsbAudioRuntime.manager = usbAudio
        usbJob = lifecycleScope.launch {
            usbAudio.devices.collect { com.sonora.playback.PlaybackRuntime.usbAudio.value = it }
        }
        if (savedInstanceState == null) diagnosticIntent(intent)
        // The listener's animation-speed choice (and the system animator
        // scale) reach every Compose animation via the window recomposer.
        systemScaleObserver = SonoraAppMotion.followSystemScale(this)
        val motionRecomposer = window.decorView.createLifecycleAwareWindowRecomposer(
            SonoraAppMotion.durationScale, lifecycle,
        )
        setContent(parent = motionRecomposer) {
            com.sonora.ui.settings.ApplyDisplayPreference()
            val model: PlayerViewModel = viewModel()
            val context = LocalContext.current
            val owner = LocalLifecycleOwner.current
            LaunchedEffect(model, owner) { model.observeProgress(owner.lifecycle) }
            val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
            fun granted() = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            var hasPermission by remember { mutableStateOf(granted()) }
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
                hasPermission = allowed
                if (allowed) model.permissionGranted() else model.permissionLost()
            }
            var notificationPermissionRequested by rememberSaveable { mutableStateOf(false) }
            val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
            DisposableEffect(owner, permission) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        hasPermission = granted()
                        if (hasPermission) model.permissionGranted() else model.permissionLost()
                    }
                }
                owner.lifecycle.addObserver(observer)
                onDispose { owner.lifecycle.removeObserver(observer) }
            }
            val library by model.library.collectAsStateWithLifecycle()
            val playback = model.playback.collectAsStateWithLifecycle()
            // Observe only until playback starts. Reading the position-bearing
            // State in composition here invalidates the activity on every tick.
            LaunchedEffect(playback) {
                if (Build.VERSION.SDK_INT < 33 || notificationPermissionRequested) return@LaunchedEffect
                snapshotFlow { playback.value.let { it.playing && it.currentId != null } }.first { it }
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    notificationPermissionRequested = true
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            val signal by model.diagnostics.collectAsStateWithLifecycle(com.sonora.core.audio.AudioSignalPathDiagnostics())
            val appSettings by model.settings.collectAsStateWithLifecycle()
            SideEffect { SonoraAppMotion.speed = appSettings.animationSpeed }
            val backupStatus by model.backupStatus.collectAsStateWithLifecycle()
            val backupPreview by model.backupPreview.collectAsStateWithLifecycle()
            val query by model.searchQuery.collectAsStateWithLifecycle()
            val localMatches by model.searchResults.collectAsStateWithLifecycle()
            val searchResults = localMatches.tracks.takeIf { localMatches.query == query.trim() }.orEmpty()
            val folderPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {uri -> uri?.let(model::addFolder)}
            val backupExportPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {uri -> uri?.let(model::exportBackup)}
            val backupImportPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {uri -> uri?.let(model::importBackup)}
            // Performance profile forces the reduced-effects path (spec §9.2);
            // it never overrides an explicit reducedEffects choice either way.
            SonoraTheme(
                reducedEffects = appSettings.reducedEffects,
                pureAmoled = appSettings.pureAmoled,
                renderProfile = appSettings.renderProfile,
            ) {
                backupPreview?.let { backup ->
                    val action = if (backup.legacy) stringResource(R.string.import_missing) else stringResource(R.string.replace_data)
                    AlertDialog(
                        onDismissRequest = model::cancelRestore,
                        title = { Text(stringResource(R.string.restore_title, action)) },
                        text = {
                            val effects = if (backup.legacy) stringResource(R.string.legacy_restore)
                            else stringResource(R.string.restore_help)
                            androidx.compose.foundation.layout.Column {
                                Text(stringResource(R.string.restore_counts, backup.playlists.size, backup.favorites.size, backup.events.size))
                                Text(effects)
                            }
                        },
                        confirmButton = { TextButton(onClick = model::confirmRestore) { Text(action) } },
                        dismissButton = { TextButton(onClick = model::cancelRestore) { Text(stringResource(R.string.cancel)) } },
                    )
                }
                SonoraAppScaffold(library,playback,signal,hasPermission,
                    onPermission={launcher.launch(permission)},
                    onSettings={startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,"package:$packageName".toUri()))},
                    onRefresh={model.refresh(hasPermission)},onAddFolder={folderPicker.launch(null)},onRemoveFolder=model::removeFolder,onPlay=model::play,onPlaySelection=model::playSelection,onPlayGroup=model::playGroup,onEnqueue=model::enqueue,
                    replay=model.replay,onReplayRange=model::replayRange,
                    onToggle=model::toggle,onSeek=model::seek,onNext=model::next,onPrevious=model::previous,
                    onFavorite=model::favorite,onCreatePlaylist=model::createPlaylist,onAddToPlaylist=model::addToPlaylist,onPinPlaylist=model::pinPlaylist,onDeletePlaylist=model::deletePlaylist,onCreateYtmPlaylist=model::createYtmPlaylist,onAddToYtmPlaylist=model::addToYtmPlaylist,onDeleteYtmPlaylist=model::deleteYtmPlaylist,
                    onQueueSelect=model::selectQueue,onMoveQueue=model::moveQueueItem,onRepeat=model::repeat,onShuffle=model::shuffle,onBackend=model::selectBackend,
                    query=query,onQuery=model::search,searchResults=searchResults,
                    appSettings=appSettings,backupStatus=backupStatus?.let {
                        stringResource(it.id, *it.counts.toTypedArray())
                    }.orEmpty(),onAppSettings=model::updateSettings,onFullRescan=model::fullRescan,
                    onExportBackup={backupExportPicker.launch("sonora-local-backup.json")},onImportBackup={backupImportPicker.launch(arrayOf("application/json","text/json","*/*"))},
                    ytmSearch=model.ytmSearch,ytmHome=model.ytmHome,ytmBrowse=model.ytmBrowse,ytmLibrary=model.ytmLibrary,ytmExplore=model.ytmExplore,driveSearch=model.driveSearch,
                    radio=model.radio,driveImport=model.driveImport,
                    onVisitYtmLibrary={model.refreshYtmLibrary()}, onRefreshYtmLibrary={model.refreshYtmLibrary(force=true)},
                    onRefreshYtmHome={model.refreshYtmHome()},onRefreshYtmExplore={model.refreshYtmExplore()},onLoadYtmBrowse=model::loadYtmBrowse,onEnqueueTrack=model::enqueueTrack,onFillSimilarQueue=model::fillQueueWithSimilar,
                    openNowPlayingRequest=openNowPlayingRequest)
            }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent);setIntent(intent);diagnosticIntent(intent)
        if (intent.action == ACTION_OPEN_NOW_PLAYING) openNowPlayingRequest++
    }
    override fun onDestroy() {
        SonoraRenderQualityMonitor.detach(window)
        usbJob?.cancel(); usbJob = null
        if (::usbAudio.isInitialized) {
            if (com.sonora.playback.PlaybackRuntime.usbRouteManager === usbAudio) com.sonora.playback.PlaybackRuntime.usbRouteManager = null
            if (com.sonora.core.audio.usb.UsbAudioRuntime.manager === usbAudio) com.sonora.core.audio.usb.UsbAudioRuntime.manager = null
            usbAudio.stop()
        }
        systemScaleObserver?.let { contentResolver.unregisterContentObserver(it) }
        systemScaleObserver = null
        super.onDestroy()
    }
    private fun diagnosticIntent(intent: Intent) {
        if(!BuildConfig.DEBUG || !intent.hasExtra("labCommand")) return
        startService(Intent(this,com.sonora.playback.PlaybackService::class.java).setAction("SONORA_LAB").putExtras(intent.extras!!))
    }
}
