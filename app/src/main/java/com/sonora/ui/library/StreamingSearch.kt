package com.sonora.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import com.sonora.addon.AddonSong
import com.sonora.player.AddonSearchUiState
import com.sonora.ui.GlassSurface
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.playback.DriveLink
import com.sonora.playback.DriveSources
import com.sonora.player.YtmSearchUiState
import com.sonora.ui.time
import com.sonora.ytm.YtmSong

/** Which source the Search page is showing; switched by the toggle on that page. */
internal enum class SearchScope { Local, YoutubeMusic, Addons }

/** Individual streaming sections, selected by the active [SearchScope]. */
internal enum class SearchSection { Drive, YoutubeMusic, Addons }

/**
 * Streaming catalogue sections for the search page, emitted into its
 * LazyColumn. Every song the selected providers returned is listed —
 * no preview cap.
 */
internal fun LazyListScope.streamingSearchItems(
    query: String,
    pauseLocal: () -> Unit,
    ytmState: YtmSearchUiState,
    onPlayYtmSong: (YtmSong) -> Unit,
    addonState: AddonSearchUiState,
    onPlayAddonSong: (AddonSong) -> Unit,
    driveState: com.sonora.player.DriveSearchUiState = com.sonora.player.DriveSearchUiState(),
    onPlayDrive: (String, String?) -> Unit = { _, _ -> },
    sections: Set<SearchSection> = SearchSection.entries.toSet(),
) {
    if (query.isBlank()) return
    if (SearchSection.Drive in sections) driveState.folderId?.let {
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
                Text(driveState.folderError, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall)
            }
            driveState.folderFiles.isEmpty() -> item(key = "drive-folder-empty") {
                Text(
                    "No audio files found in this folder.",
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
    if (SearchSection.Drive in sections) driveState.driveId?.let { driveId ->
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
                        "Shared link · anyone with the link can play",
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
    if (SearchSection.YoutubeMusic in sections) {
    item(key = "ytm-heading") {
        Text(
            "YouTube Music",
            Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 6.dp),
            style = MaterialTheme.typography.titleMedium,
        )
    }
    when {
        ytmState.loading -> item(key = "ytm-loading") {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        }
        ytmState.error != null -> item(key = "ytm-error") {
            Text(ytmState.error, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall)
        }
        ytmState.songs.isNotEmpty() -> items(ytmState.songs, key = { "ytm:" + it.videoId }) { song ->
            val track = song.toTrack()
            val context = LocalContext.current
            Row(
                Modifier.fillMaxWidth().clickable { pauseLocal(); onPlayYtmSong(song) }
                    .padding(horizontal = 24.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactCover(track, false)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(
                        song.artist + if (song.isVideo) " · Video" else "",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SourcePill("YTM")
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
        else -> item(key = "ytm-empty") {
            Text(
                "No YouTube Music matches",
                Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    }
    if (SearchSection.Addons in sections && (addonState.loading || addonState.songs.isNotEmpty() || addonState.error != null)) {
        item(key = "addon-heading") {
            Text(
                "Addons",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 6.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        when {
            addonState.loading -> item(key = "addon-loading") {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            }
            addonState.error != null -> item(key = "addon-error") {
                Text(addonState.error, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall)
            }
            else -> items(addonState.songs, key = { "addon:" + it.configId + ":" + it.trackId }) { song ->
                Row(
                    Modifier.fillMaxWidth().clickable { pauseLocal(); onPlayAddonSong(song) }
                        .padding(horizontal = 24.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactCover(song.toTrack(), false)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(
                            song.artist + " · " + song.formatLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SourcePill("ADDON")
                    if (song.durationMs > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text(time(song.durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Card at the top of Search that opens the Drive link import dialog. */
@androidx.compose.runtime.Composable
internal fun DriveImportSection(onPlayDrive: (String, String?) -> Unit, onOpenFolder: (String) -> Unit = {}) {
    var open by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current.applicationContext
    var saved by remember(context) { mutableStateOf(DriveSources.all(context)) }
    GlassSurface(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Google Drive", style = MaterialTheme.typography.titleMedium)
            Text(
                "Paste a shared Drive link and stream it like a local track.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton({ open = true }, Modifier.fillMaxWidth()) { Text("Import Drive link") }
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
                        }) { Text("Remove") }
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
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Drive link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    link, { link = it; error = null },
                    label = { Text("Google Drive shared-file link") },
                    placeholder = { Text("https://drive.google.com/file/d/...") },
                    isError = error != null,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Text(
                    "The file must be shared as anyone with the link. It streams like a local track.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        confirmButton = {
            TextButton({
                val folder = DriveLink.parseFolderId(link)
                val id = DriveLink.parseId(link)
                when {
                    folder != null -> { onOpenFolder(folder); onDismiss() }
                    id != null -> { onPlayDrive(id, null); onDismiss() }
                    else -> error = "That does not look like a Google Drive shared-file or folder link."
                }
            }) { Text("Import") }
        },
    )
}
