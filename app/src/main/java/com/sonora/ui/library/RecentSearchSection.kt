package com.sonora.ui.library

import androidx.compose.ui.platform.LocalResources
import com.sonora.R
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import com.sonora.data.*
import com.sonora.player.LibraryState
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.theme.SonoraTokens
import com.sonora.ytm.YtmShelfItem
import com.sonora.ytm.YtmSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun visibleRecent(items: List<RecentSearch>, query: String, focused: Boolean, expanded: Boolean) = when {
    query.isNotBlank() -> emptyList()
    focused || expanded -> items
    else -> items.take(5)
}

internal fun YtmShelfItem.searchItem(): RecentSearch? {
    val id = browseId ?: return null
    val type = when {
        id.startsWith("UC") -> SearchItemType.ARTIST
        id.startsWith("MPRE") || id.startsWith("OLAK") -> SearchItemType.ALBUM
        id.startsWith("VL") || id.startsWith("PL") -> SearchItemType.PLAYLIST
        else -> return null
    }
    return RecentSearch(SearchSource.YTM, type, id, title, subtitle, artworkUrl)
}

internal fun YtmSong.searchItem() = RecentSearch(SearchSource.YTM, SearchItemType.TRACK, videoId,
    title, artist, artworkUrl, album = album, durationMs = durationMs, isVideo = toTrack().hasVideo)

// Imported playlists live in a separate Room table from playlists created in the library.
private const val IMPORT_PREFIX = "imported:"

internal fun ImportedPlaylistEntity.searchItem() = RecentSearch(
    SearchSource.LOCAL, SearchItemType.PLAYLIST, IMPORT_PREFIX + playlistId, title, "Playlist",
    coverUrl?.takeIf(String::isLocalUri),
)

internal fun Track.searchItem(): RecentSearch? = when {
    uri.isLocalUri() -> RecentSearch(SearchSource.LOCAL, SearchItemType.TRACK, id, title, artist,
        artworkUri?.takeIf(String::isLocalUri))
    uri.isYtmSourceFor(id) -> RecentSearch(SearchSource.YTM, SearchItemType.TRACK, id.removePrefix("ytm:"),
        title, artist, artworkUri, album = album, durationMs = durationMs, isVideo = hasVideo)
    else -> null
}

internal fun String.isLocalUri() = startsWith("content://") || startsWith("file:/") || startsWith("/")

internal fun List<Track>.localTracks() = mapNotNull { track ->
    when {
        !track.uri.isLocalUri() -> null
        track.artworkUri?.isLocalUri() == false -> track.copy(artworkUri = null)
        else -> track
    }
}

internal fun LibraryState.localSearchLibrary() = copy(
    tracks = tracks.localTracks(),
    playlists = playlists.map { if (it.coverUrl?.isLocalUri() == false) it.copy(coverUrl = null) else it },
)

internal fun LibraryState.localItem(type: SearchItemType, id: String): RecentSearch? {
    fun item(title: String, subtitle: String, art: String?) =
        RecentSearch(SearchSource.LOCAL, type, id, title, subtitle, art?.takeIf(String::isLocalUri))
    return when (type) {
        SearchItemType.TRACK -> tracks.find { it.id == id && it.uri.isLocalUri() }?.searchItem()
        SearchItemType.ARTIST -> tracks.find { it.artist == id }?.let { item(it.artist, "Artist", it.artworkUri) }
        SearchItemType.ALBUM -> tracks.filter { albumKey(it) == id }.albumCover()?.let {
            item(it.album, it.albumArtist.ifBlank { it.artist }, it.artworkUri)
        }
        SearchItemType.PLAYLIST -> playlists.find { it.id == id }?.let { list ->
            val first = playlistTracks.filter { it.playlistId == id }.minByOrNull { it.position }
            item(list.name, "Playlist", list.coverUrl ?: tracks.find { it.id == first?.trackId }?.artworkUri)
        }
    }
}

internal fun Track.readable(context: Context): Boolean = runCatching {
    when {
        uri.startsWith("/") -> File(uri).canRead()
        uri.isLocalUri() -> context.contentResolver.openAssetFileDescriptor(uri.toUri(), "r")?.use { true } == true
        else -> false
    }
}.getOrDefault(false)

@Composable
internal fun rememberSearchSelection(
    history: RecentSearches, library: LibraryState, onOpen: (String, String?) -> Unit,
    onPlay: (List<Track>, String) -> Unit, onYtmBrowse: (String, String?) -> Unit,
    onPlayYtmSong: (YtmSong) -> Unit,
): (RecentSearch?, List<Track>?) -> Unit {
    val resources = LocalResources.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    fun unavailable() {
        Toast.makeText(context, resources.getString(R.string.missing_recent), Toast.LENGTH_SHORT).show()
    }
    return select@{ item, queue ->
        focus.clearFocus()
        if (item == null) return@select unavailable()
        val id = item.stableId
        if (item.source == SearchSource.YTM) {
            history.select(item)
            if (item.itemType == SearchItemType.TRACK) {
                onPlayYtmSong(YtmSong(id, item.title, item.subtitle, item.album, item.durationMs, item.artworkUri, isVideo = item.isVideo))
            } else onYtmBrowse(id, null)
        } else if (item.itemType == SearchItemType.TRACK) {
            val track = library.tracks.find { it.id == id && it.uri.isLocalUri() } ?: return@select unavailable()
            scope.launch {
                if (!withContext(Dispatchers.IO) { track.readable(context) }) return@launch unavailable()
                history.select(requireNotNull(track.searchItem()))
                onPlay(queue ?: listOf(track), id)
            }
        } else if (item.itemType == SearchItemType.PLAYLIST && id.startsWith(IMPORT_PREFIX)) {
            scope.launch {
                val saved = LibraryDatabase.get(context).imports().observePlaylists().first()
                val list = saved.find { it.playlistId == id.removePrefix(IMPORT_PREFIX) } ?: return@launch unavailable()
                history.select(list.searchItem())
                onOpen("legacyPlaylist", list.playlistId)
            }
        } else {
            val resolved = library.localItem(item.itemType, id) ?: return@select unavailable()
            history.select(resolved)
            onOpen(item.itemType.name.lowercase(), id)
        }
    }
}

@Composable
internal fun RecentSearchSection(
    items: List<RecentSearch>, showAll: Boolean, onExpand: () -> Unit, onSelect: (RecentSearch) -> Unit,
    onRemove: (RecentSearch) -> Unit, onClear: () -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent searches", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = onClear) { Text("Clear", color = SonoraTokens.Accent) }
        }
        items.forEach { item -> key(item.key) { SearchItemRow(item, { onSelect(item) }, { onRemove(item) }) } }
        if (showAll) TextButton(onClick = onExpand) { Text("See all", color = SonoraTokens.Accent) }
    }
}

@Composable
internal fun SearchItemRow(item: RecentSearch, onClick: () -> Unit, onRemove: (() -> Unit)? = null) {
    val artist = item.itemType == SearchItemType.ARTIST
    val label = item.itemType.name.lowercase().replaceFirstChar { it.uppercase() }
    val subtitle = item.subtitle.ifBlank { label } + if (item.source == SearchSource.LOCAL) " · Local" else ""
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(if (artist) CircleShape else RoundedCornerShape(10.dp))
            .background(SonoraTokens.AccentContainer), contentAlignment = Alignment.Center) {
            Glyph(if (artist) Symbol.Person else Symbol.Album, Modifier.size(20.dp))
            val art = item.artworkUri
            if (!art.isNullOrBlank() && (item.source == SearchSource.YTM || art.isLocalUri())) {
                AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onRemove != null) IconButton(onRemove, Modifier.size(48.dp).semantics {
            contentDescription = "Remove " + item.title + " from recent searches"
        }) { Glyph(Symbol.Close, Modifier.size(18.dp)) }
    }
}
