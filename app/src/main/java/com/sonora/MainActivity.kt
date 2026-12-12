package com.sonora

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sonora.player.PlayerViewModel
import com.sonora.ui.PlayerScreen
import com.sonora.ui.theme.SonoraTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        diagnosticIntent(intent)
        setContent {
            val model: PlayerViewModel = viewModel()
            val context = LocalContext.current
            val owner = LocalLifecycleOwner.current
            val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
            fun granted() = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            var hasPermission by remember { mutableStateOf(granted()) }
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
                hasPermission = allowed
                if (allowed) model.refresh(true) else model.permissionLost()
            }
            DisposableEffect(owner, permission) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        hasPermission = granted()
                        if (hasPermission) model.refresh(true) else model.permissionLost()
                    }
                }
                owner.lifecycle.addObserver(observer)
                onDispose { owner.lifecycle.removeObserver(observer) }
            }
            val library by model.library.collectAsStateWithLifecycle()
            val playback by model.playback.collectAsStateWithLifecycle()
            val signal by model.diagnostics.collectAsStateWithLifecycle()
            val backend by model.backend.collectAsStateWithLifecycle()
            var dark by rememberSaveable {mutableStateOf(true)}
            val folderPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {uri -> uri?.let(model::addFolder)}
            SonoraTheme(dark) {
                PlayerScreen(library,playback,signal,backend,hasPermission,
                    onPermission={launcher.launch(permission)},
                    onSettings={startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))},
                    onRefresh={model.refresh(hasPermission)},onAddFolder={folderPicker.launch(null)},onPlay=model::play,onPlayGroup=model::playGroup,
                    onToggle=model::toggle,onSeek=model::seek,onNext=model::next,onPrevious=model::previous,
                    onFavorite=model::favorite,onCreatePlaylist=model::createPlaylist,onAddToPlaylist=model::addToPlaylist,
                    onQueueSelect=model::selectQueue,onRepeat=model::repeat,onShuffle=model::shuffle,onBackend=model::selectBackend,onTheme={dark=!dark})
            }
        }
    }
    override fun onNewIntent(intent: Intent) {super.onNewIntent(intent);setIntent(intent);diagnosticIntent(intent)}
    private fun diagnosticIntent(intent: Intent) {
        if(!BuildConfig.DEBUG || !intent.hasExtra("labCommand")) return
        startService(Intent(this,com.sonora.playback.PlaybackService::class.java).setAction("SONORA_LAB").putExtras(intent.extras!!))
    }
}
