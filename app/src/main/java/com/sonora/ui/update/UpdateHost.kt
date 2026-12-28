package com.sonora.ui.update

import com.sonora.ui.glass.*

import com.sonora.R
import androidx.compose.ui.res.stringResource
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.sonora.BuildConfig
import com.sonora.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun UpdateSettings() {
    val updates = SoftwareUpdates
    val session = updates.session
    val state = session.state
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.upd_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.titleLarge)
        Text(when (state) {
            UpdateState.Checking -> stringResource(R.string.upd_checking)
            UpdateState.UpToDate -> stringResource(R.string.upd_current)
            is UpdateState.Error -> stringResource(state.reason.label, state.reason.status)
            UpdateState.Idle -> stringResource(R.string.upd_intro)
            else -> stringResource(R.string.upd_available) + " · " + session.release?.tag
        })
        if (session.release != null) OutlinedButton({ session.visible = true }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.upd_title))
        }
        Button({ updates.check() }, Modifier.fillMaxWidth(), enabled = updates.initialized && !session.busy) { Text(stringResource(R.string.upd_check)) }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.upd_auto), Modifier.weight(1f))
            Switch(updates.auto, updates::setAuto, enabled = updates.initialized)
        }
    }
}

@Composable
private fun Banner(url: String) {
    // Fetch through the same redirect policy as APKs. Coil only receives bounded bytes.
    val bytes by produceState<ByteArray?>(null, url) {
        value = withContext(Dispatchers.IO) { runCatching { UpdateRequest().banner(url) }.getOrNull() }
    }
    val data = bytes ?: return
    val context = LocalContext.current
    val painter = rememberAsyncImagePainter(remember(data) {
        ImageRequest.Builder(context).data(data).size(960, 540).allowHardware(false).build()
    })
    if (painter.state is AsyncImagePainter.State.Success) Image(painter, null,
        Modifier.padding(top = 12.dp).fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(16.dp)),
        contentScale = ContentScale.Crop)
}

private fun Context.message(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

private fun install(context: Context) {
    val session = SoftwareUpdates.session
    val file = (session.state as? UpdateState.ReadyToInstall)?.file ?: return
    if (!file.isFile) return session.failed(UpdateFailure(R.string.upd_missing))
    try {
        if (!context.packageManager.canRequestPackageInstalls()) return context.message(R.string.upd_denied)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".share", file)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        context.message(R.string.upd_installer)
    } catch (_: SecurityException) {
        context.message(R.string.upd_blocked)
    }
}

@Composable
internal fun UpdateHost() {
    val context = LocalContext.current
    val updates = SoftwareUpdates
    LaunchedEffect(Unit) { updates.start(context) }
    val session = updates.session
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { install(context) }
    val release = session.release ?: return
    if (!session.visible) return
    val state = session.state
    var explain by remember { mutableStateOf(false) }
    Dialog({ session.visible = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.padding(horizontal = 16.dp).fillMaxHeight(.9f), contentAlignment = Alignment.Center) {
            UpdateCard(release, state, action = {
                when {
                    state is UpdateState.Downloading -> updates.cancel()
                    state is UpdateState.ReadyToInstall -> {
                        if (context.packageManager.canRequestPackageInstalls()) install(context) else explain = true
                    }
                    state is UpdateState.Error && state.duringCheck -> updates.check()
                    else -> updates.download()
                }
            }, later = {
                if (state is UpdateState.ReadyToInstall) session.visible = false else updates.snooze()
            }, github = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, release.url.toUri()))
                } catch (_: ActivityNotFoundException) { context.message(R.string.upd_browser) }
            }) { release.banner?.let { key(it) { Banner(it) } } }
        }
    }
    if (explain) GlassAlertDialog(onDismissRequest = { explain = false }, title = { Text(stringResource(R.string.upd_allow)) },
        text = { Text(stringResource(R.string.upd_permission)) },
        confirmButton = { TextButton({
            explain = false
            try {
                launcher.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, ("package:" + context.packageName).toUri()))
            } catch (_: ActivityNotFoundException) { context.message(R.string.upd_settings_error) }
        }) { Text(stringResource(R.string.upd_settings)) } }, dismissButton = { TextButton({ explain = false }) { Text(stringResource(R.string.upd_later)) } })
}
