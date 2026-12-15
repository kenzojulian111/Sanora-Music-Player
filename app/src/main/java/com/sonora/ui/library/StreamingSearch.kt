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
import com.sonora.addon.AddonSong
import com.sonora.player.AddonSearchUiState
import com.sonora.player.YtmSearchUiState
import com.sonora.ui.time
import com.sonora.ytm.YtmSong

/**
 * Streaming catalogue sections for the search page, emitted into the same
 * LazyColumn as the local results so the whole page scrolls as one list.
 * Every song the providers returned is listed — no preview cap.
 */
internal fun LazyListScope.streamingSearchItems(
    query: String,
    pauseLocal: () -> Unit,
    ytmState: YtmSearchUiState,
    onPlayYtmSong: (YtmSong) -> Unit,
    addonState: AddonSearchUiState,
    onPlayAddonSong: (AddonSong) -> Unit,
    driveState: com.sonora.player.DriveSearchUiState = com.sonora.player.DriveSearchUiState(),
    onPlayDrive: (String) -> Unit = {},
) {
    if (query.isBlank()) return
    driveState.driveId?.let { driveId ->
        item(key = "drive-heading") {
            Text(
                "Google Drive",
                Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 6.dp),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        item(key = "drive-row") {
            Row(
                Modifier.fillMaxWidth().clickable { pauseLocal(); onPlayDrive(driveId) }
                    .padding(horizontal = 24.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // No local artwork for a shared file; the pill identifies the source.
                Spacer(Modifier.size(48.dp))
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
    if (addonState.loading || addonState.songs.isNotEmpty() || addonState.error != null) {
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
