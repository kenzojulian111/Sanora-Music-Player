package com.sonora.ui.library

import com.sonora.ui.glass.*

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.sonora.ui.GlassSurface
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.playback.DriveLink
import com.sonora.playback.DriveSources
import com.sonora.player.YtmSearchUiState
import androidx.compose.animation.core.FiniteAnimationSpec
import com.sonora.ui.time
import com.sonora.ytm.YtmSong

internal fun LazyListScope.driveItems(
    query: String, driveState: com.sonora.player.DriveSearchUiState,
    pauseLocal: () -> Unit, onPlayDrive: (String, String?) -> Unit,
) {
    driveState.folderId?.takeIf { it == DriveLink.parseFolderId(query) }?.let {
        item(key = "drive-folder-heading") {
            Text(
                "Google Drive folder",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 6.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        when {
            driveState.folderLoading -> item(key = "drive-folder-loading") {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            }
            driveState.folderError != null -> item(key = "drive-folder-error") {
                Text(stringResource(R.string.drive_error), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall)
            }
            driveState.folderFiles.isEmpty() -> item(key = "drive-folder-empty") {
                Text(
                    stringResource(R.string.no_audio),
                    Modifier.padding(horizontal = 24.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> items(driveState.folderFiles, key = { "drive-file:" + it.id }) { file ->
                Row(
                    Modifier.fillMaxWidth().clickable { pauseLocal(); onPlayDrive(file.id, file.name) }
                        .padding(horizontal = 24.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Drive listings carry no artwork of their own; a played
                    // file's cached cover is shown, otherwise the standard
                    // placeholder. Fetching covers for every row would mean
                    // downloading each file's metadata.
                    val track = remember(file.id, file.artworkUri) {
                        com.sonora.data.Track("drive://${file.id}", "drive://${file.id}",
                            file.name.substringBeforeLast('.'), "Google Drive", "Google Drive", 0, null, file.artworkUri)
                    }
                    CompactCover(track, false)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Shared folder",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SourcePill("DRIVE")
                }
            }
        }
    }
    driveState.driveId?.takeIf { it == DriveLink.parseId(query) }?.let { driveId ->
        item(key = "drive-heading") {
            Text(
                "Google Drive",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 6.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        item(key = "drive-row") {
            Row(
                Modifier.fillMaxWidth().clickable { pauseLocal(); onPlayDrive(driveId, null) }
                    .padding(horizontal = 24.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // No local artwork for a shared file; the pill identifies the source.
                val driveTrack = remember(driveId) {
                    com.sonora.data.Track("drive://$driveId", "drive://$driveId", "Google Drive audio", "Google Drive", "Google Drive", 0, null, null)
                }
                CompactCover(driveTrack, false)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Google Drive audio", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.shared_link),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SourcePill("DRIVE")
            }
        }
    }
}

internal fun LazyListScope.youtubeItems(
    state: ResultSections, active: Boolean, fade: FiniteAnimationSpec<Float>?, onPlayYtmSong: (YtmSong) -> Unit,
    onCard: (com.sonora.data.RecentSearch) -> Unit, showAll: Boolean, toggleAll: () -> Unit,
) {
    val resultFade: LazyItemScope.() -> Modifier = {
        Modifier.animateItem(fadeInSpec = fade, placementSpec = null, fadeOutSpec = fade)
    }
    val ytmState = state.youtube
    val waiting = ytmState.pending || state.isYtmLoading
    val cards = if (waiting) emptyList() else ytmState.cards.mapNotNull { it.searchItem() }.distinctBy { it.stableId }
    val preview = 5
    val cardLimit = if (showAll) cards.size else minOf(cards.size, if (ytmState.songs.isEmpty()) preview else 2)
    val songs = if (showAll) ytmState.songs else ytmState.songs.take(preview - cardLimit)
    item(key = "ytm-heading") {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("YouTube Music", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (cards.size + ytmState.songs.size > preview || cards.size > cardLimit || showAll) {
                TextButton(toggleAll) { Text(if (showAll) "Show less" else "See all") }
            }
        }
    }
    items(cards.take(cardLimit), key = { "card:" + it.stableId }) { card ->
        Box(resultFade().padding(horizontal = 24.dp)) { SearchItemRow(card, { onCard(card) }) }
    }
    when {
        state.isYtmLoading -> item(key = "ytm-loading") {
            Box(resultFade()) { SearchSkeleton(active, state.skeletonRows) }
        }
        waiting -> Unit
        ytmState.error != null -> item(key = "ytm-error") {
            Text(stringResource(R.string.search_error), resultFade().padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall)
        }
        songs.isNotEmpty() -> items(songs, key = { "ytm:" + it.videoId }) { song ->
            val track = song.toTrack()
            val context = LocalContext.current
            Row(
                resultFade().fillMaxWidth().clickable { onPlayYtmSong(song) }
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    com.sonora.ui.CoverArt(track, Modifier.size(48.dp), cornerRadius = 10.dp, pixels = 160)
                    if (track.id == com.sonora.ui.theme.LocalActiveTrack.current) com.sonora.ui.theme.MiniEqualizer(Modifier.align(Alignment.Center))
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(
                        (if (song.hasArtist) song.artist else stringResource(R.string.unknown_artist)) +
                            if (song.isVideo) " · Video" else "",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = {
                    com.sonora.data.YtmDownloadWorker.enqueue(context, track)
                    android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
                }, modifier = Modifier.size(38.dp)) {
                    Glyph(Symbol.Download, Modifier.size(18.dp))
                }
                if (song.durationMs > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text(time(song.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        cards.isEmpty() -> item(key = "ytm-empty") {
            Text(
                stringResource(R.string.no_ytm),
                resultFade().padding(horizontal = 24.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Saved folders and link import in the Google Drive sheet. */
@androidx.compose.runtime.Composable
internal fun DriveImportSection(onPlayDrive: (String, String?) -> Unit, onOpenFolder: (String) -> Unit = {}) {
    var open by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current.applicationContext
    var saved by remember(context) { mutableStateOf(DriveSources.all(context)) }
    GlassSurface(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Google Drive", style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.paste_drive),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton({ open = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_drive)) }
            if (saved.isNotEmpty()) {
                Text("Saved folders", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                saved.forEach { folderId ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenFolder(folderId) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Glyph(Symbol.Folder, Modifier.size(18.dp))
                        Text(
                            folderId.take(22) + if (folderId.length > 22) "…" else "",
                            Modifier.weight(1f).padding(horizontal = 8.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton({
                            DriveSources.remove(context, folderId)
                            saved = DriveSources.all(context)
                        }) { Text(stringResource(R.string.remove)) }
                    }
                }
            }
        }
    }
    if (open) DriveImportDialog({ open = false }, onPlayDrive) { folderId ->
        DriveSources.add(context, folderId)
        saved = DriveSources.all(context)
        onOpenFolder(folderId)
    }
}

/** Paste-a-link import for a shared Google Drive audio file, like Import Spotify. */
@androidx.compose.runtime.Composable
internal fun DriveImportDialog(onDismiss: () -> Unit, onPlayDrive: (String, String?) -> Unit, onOpenFolder: (String) -> Unit = {}) {
    var link by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_drive)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    link, { link = it; error = null },
                    label = { Text(stringResource(R.string.drive_hint)) },
                    placeholder = { Text("https://drive.google.com/file/d/...") },
                    isError = error != null,
                )
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Text(
                    stringResource(R.string.drive_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            TextButton({
                val folder = DriveLink.parseFolderId(link)
                val id = DriveLink.parseId(link)
                when {
                    folder != null -> { onOpenFolder(folder); onDismiss() }
                    id != null -> { onPlayDrive(id, null); onDismiss() }
                    else -> error = R.string.bad_drive
                }
            }) { Text(stringResource(R.string.import_link)) }
        },
    )
}
