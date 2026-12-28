package com.sonora.ui.library

import com.sonora.ui.glass.*

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sonora.R
import com.sonora.data.PlaylistEntity
import com.sonora.data.YtmPlaylistCache
import com.sonora.ui.theme.GlassTokens
import com.sonora.ui.theme.SonoraMotion
import com.sonora.ui.theme.motionDuration
import com.sonora.ui.theme.rememberReduceMotionEnabled
import com.sonora.ui.theme.SonoraTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

enum class PlaylistDestination { LOCAL, YTM }

enum class PlaylistWriteError {
    OFFLINE,
    TIMEOUT,
    UNAUTHORIZED,
    FORBIDDEN,
    UNCONFIRMED,
    ACCOUNT_CHANGED,
    LOCAL_TRACK,
    PARTIAL,
    CACHE,
    UNAVAILABLE,
}

@Composable
internal fun CreatePlaylistDialog(
    accountKey: String?,
    remoteAvailable: Boolean,
    onLocal: (String) -> Unit,
    onRemote: suspend (String, String, String) -> PlaylistWriteError?,
    onSignIn: () -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    var destination by remember { mutableStateOf(PlaylistDestination.LOCAL) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    val remote = destination == PlaylistDestination.YTM
    val submission = rememberSubmission(onDismiss)
    PlaylistDialog(R.string.playlist_create_title, submission, confirm = {
        Button(enabled = canCreatePlaylist(destination, accountKey, title, submission.busy, remoteAvailable), onClick = {
            val name = title.trim()
            val details = description.trim()
            if (remote) {
                if (accountKey != null) submission.submit { onRemote(accountKey, name, details) }
            } else submission.submit { onLocal(name); null }
        }) { Text(stringResource(R.string.create)) }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DestinationSelector(destination, remoteAvailable, enabled = !submission.busy) {
                destination = it
                submission.clearError()
            }
            val reduced = rememberReduceMotionEnabled()
            val duration = motionDuration(SonoraMotion.Tab, reduced)
            AnimatedContent(
                targetState = destination,
                modifier = Modifier.fillMaxWidth().animateContentSize(tween(duration, easing = SonoraMotion.EmphasizedInOut)),
                transitionSpec = {
                    (fadeIn(tween(duration, easing = SonoraMotion.FluidDecelerate)) togetherWith
                        fadeOut(tween(motionDuration(SonoraMotion.Micro, reduced), easing = SonoraMotion.QuickExit))).using(null)
                },
                label = "Playlist destination",
            ) { mode ->
                val enabled = mode == destination && !submission.busy
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!remoteAvailable) {
                        Text(stringResource(R.string.playlist_unavailable), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (mode == PlaylistDestination.YTM && accountKey == null) {
                        Text(stringResource(R.string.playlist_login_hint))
                        Button(onSignIn, Modifier.fillMaxWidth(), enabled = enabled) {
                            Text(stringResource(R.string.playlist_sign_in), textAlign = TextAlign.Center)
                        }
                    } else if (mode == PlaylistDestination.YTM) {
                        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.playlist_title)) },
                            shape = GlassTokens.mini, enabled = enabled)
                        OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                            label = { Text(stringResource(R.string.playlist_description)) },
                            shape = GlassTokens.mini, enabled = enabled)
                        Text(stringResource(R.string.playlist_private), style = MaterialTheme.typography.labelLarge,
                            color = SonoraTokens.Accent)
                        if (submission.error == PlaylistWriteError.UNAUTHORIZED) {
                            TextButton({ submission.clearError(); onSignIn() }, enabled = enabled) {
                                Text(stringResource(R.string.playlist_sign_in))
                            }
                        }
                    } else {
                        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.playlist_name)) },
                            shape = GlassTokens.mini, enabled = enabled)
                        TextButton({ submission.dismiss(); onImport() }, enabled = enabled) {
                            Text(stringResource(R.string.import_spotify))
                        }
                    }
                }
            }
        }
    }
}

internal fun canCreatePlaylist(
    destination: PlaylistDestination,
    accountKey: String?,
    title: String,
    busy: Boolean,
    remoteAvailable: Boolean = false,
): Boolean {
    if (busy) return false
    return when (destination) {
        PlaylistDestination.LOCAL -> title.isNotBlank()
        PlaylistDestination.YTM -> remoteAvailable && accountKey != null && title.isNotBlank()
    }
}

@Composable
private fun DestinationSelector(
    selected: PlaylistDestination,
    remoteAvailable: Boolean,
    enabled: Boolean,
    select: (PlaylistDestination) -> Unit,
) {
    SonoraLiquidGlassSurface(Modifier.fillMaxWidth(), tier = LiquidGlassTier.LENS) {
    Row(Modifier.fillMaxWidth().selectableGroup().padding(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        PlaylistDestination.entries.forEach { option ->
            val active = option == selected
            val remote = option == PlaylistDestination.YTM
            val available = !remote || remoteAvailable
            Row(Modifier.weight(if (remote) 1.7f else 1f).heightIn(min = GlassTokens.touch).clip(CircleShape)
                .background(if (active) SonoraTokens.Accent else Color.Transparent)
                .selectable(active && available, enabled = enabled && available, role = Role.Tab) {
                    if (!active && available) select(option)
                }
                .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                if (remote) Icon(painterResource(R.drawable.ic_brand_youtube_music), null,
                    Modifier.size(17.dp), tint = if (available) Color.Unspecified else SonoraTokens.TextSecondary)
                Text(if (remote) "YouTube Music" else stringResource(R.string.playlist_local),
                    color = when {
                        active -> SonoraTokens.Canvas
                        available -> SonoraTokens.TextPrimary
                        else -> SonoraTokens.TextSecondary
                    },
                    style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            }
        }
    }
    }
}

@Composable
internal fun AddToPlaylistDialog(
    local: List<PlaylistEntity>,
    remote: List<YtmPlaylistCache>,
    canAddRemote: Boolean,
    onLocal: (String) -> Unit,
    onRemote: suspend (YtmPlaylistCache) -> PlaylistWriteError?,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = remember { PlaylistSheetState() }
    val submission = rememberSubmission { sheet.close() }
    val enabled = !sheet.closing && !submission.busy
    PlaylistSheet(stringResource(R.string.add_playlist), sheet, onDismiss, busy = submission.busy) {
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (submission.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        SubmissionError(submission)
        if (!submission.finished) {
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                if (remote.isNotEmpty()) {
                    item { PlaylistGroup("YouTube Music") }
                    if (!canAddRemote) item { Text(stringResource(R.string.playlist_error_local_track)) }
                    else items(remote, key = { "ytm:" + it.browseId }) { playlist ->
                        PlaylistChoice(playlist.title, enabled) { submission.submit { onRemote(playlist) } }
                    }
                }
                if (local.isNotEmpty()) item { PlaylistGroup(stringResource(R.string.playlist_local)) }
                items(local, key = { "local:" + it.id }) { playlist ->
                    PlaylistChoice(playlist.name, enabled) { submission.submit { onLocal(playlist.id); null } }
                }
                if (local.isEmpty() && remote.isEmpty()) item { Text(stringResource(R.string.playlist_create_hint)) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ sheet.close() }, enabled = enabled) {
                Text(stringResource(if (submission.finished) R.string.done else R.string.cancel))
            }
            if (!submission.finished) TextButton({ sheet.close(onCreate) }, enabled = enabled) {
                Text(stringResource(R.string.playlist_create_title))
            }
        }
    }
}

@Composable
private fun PlaylistGroup(title: String) {
    Text(title, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = SonoraTokens.Accent)
}

@Composable
private fun PlaylistChoice(title: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = GlassTokens.touch).clip(GlassTokens.mini)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart) {
        Text(title, color = if (enabled) SonoraTokens.TextPrimary else SonoraTokens.TextSecondary)
    }
}

@Composable
internal fun DeleteYtmPlaylistDialog(
    playlist: YtmPlaylistCache,
    onDelete: suspend (YtmPlaylistCache) -> PlaylistWriteError?,
    onDismiss: () -> Unit,
) {
    val submission = rememberSubmission(onDismiss)
    PlaylistDialog(R.string.playlist_delete_remote, submission, confirm = {
        TextButton({ submission.submit { onDelete(playlist) } }, enabled = !submission.busy,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text(stringResource(R.string.playlist_delete_remote))
        }
    }) {
        Text(stringResource(R.string.playlist_delete_confirm, playlist.title), Modifier.verticalScroll(rememberScrollState()))
    }
}

@Composable
private fun rememberSubmission(onDismiss: () -> Unit): PlaylistSubmission {
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismiss)
    return remember { PlaylistSubmission(scope) { dismiss() } }
}

private class PlaylistSubmission(private val scope: CoroutineScope, private val onDismiss: () -> Unit) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<PlaylistWriteError?>(null)
        private set
    val finished get() = error == PlaylistWriteError.PARTIAL || error == PlaylistWriteError.CACHE ||
        error == PlaylistWriteError.ACCOUNT_CHANGED

    fun dismiss() { if (!busy) onDismiss() }
    fun clearError() { if (!busy && !finished) error = null }

    fun submit(action: suspend () -> PlaylistWriteError?) {
        if (busy || finished) return
        busy = true
        error = null
        scope.launch {
            error = try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { PlaylistWriteError.UNCONFIRMED }
            if (error == null) onDismiss() else busy = false
        }
    }
}

@Composable
private fun SubmissionError(submission: PlaylistSubmission) {
    submission.error?.let {
        Text(stringResource(it.messageRes()), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PlaylistDialog(
    @StringRes title: Int,
    submission: PlaylistSubmission,
    confirm: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    GlassAlertDialog(
        onDismissRequest = submission::dismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (submission.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                SubmissionError(submission)
                if (!submission.finished) content()
            }
        },
        confirmButton = { if (!submission.finished) confirm() },
        dismissButton = {
            TextButton(submission::dismiss, enabled = !submission.busy) {
                Text(stringResource(if (submission.finished) R.string.done else R.string.cancel))
            }
        },
    )
}

@StringRes
internal fun PlaylistWriteError.messageRes() = when (this) {
    PlaylistWriteError.OFFLINE -> R.string.playlist_error_offline
    PlaylistWriteError.TIMEOUT -> R.string.playlist_error_timeout
    PlaylistWriteError.UNAUTHORIZED -> R.string.playlist_error_unauthorized
    PlaylistWriteError.FORBIDDEN -> R.string.playlist_error_forbidden
    PlaylistWriteError.UNCONFIRMED -> R.string.playlist_error_unconfirmed
    PlaylistWriteError.ACCOUNT_CHANGED -> R.string.playlist_error_account_changed
    PlaylistWriteError.LOCAL_TRACK -> R.string.playlist_error_local_track
    PlaylistWriteError.PARTIAL -> R.string.playlist_error_partial
    PlaylistWriteError.CACHE -> R.string.playlist_error_cache
    PlaylistWriteError.UNAVAILABLE -> R.string.playlist_unavailable
}
