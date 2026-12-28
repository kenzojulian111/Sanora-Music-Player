package com.sonora.ui.nowplaying

import androidx.annotation.StringRes
import com.sonora.R
import com.sonora.data.DownloadStage
import com.sonora.data.Track
import com.sonora.data.isYtmSourceFor
import com.sonora.player.PlayerTheme
import com.sonora.ui.Symbol

internal data class PlayerMenuLinks(
    val enqueue: ((next: Boolean) -> Unit)? = null,
    val canAddToPlaylist: Boolean = false,
    val openAlbum: (() -> Unit)? = null,
    val openArtist: (() -> Unit)? = null,
    val openDownloads: (() -> Unit)? = null,
    val downloaded: Boolean = false,
)

internal enum class PlayerAction(@param:StringRes val label: Int, val symbol: Symbol) {
    Like(R.string.menu_like, Symbol.Star),
    Share(R.string.menu_share, Symbol.Share),
    Style(R.string.menu_player_style, Symbol.Palette),
    Video(R.string.menu_video, Symbol.Play),
    Playlist(R.string.add_playlist, Symbol.Plus),
    Radio(R.string.menu_start_radio, Symbol.Wave),
    Next(R.string.menu_play_next, Symbol.Next),
    Queue(R.string.menu_add_queue, Symbol.Queue),
    Download(R.string.menu_download, Symbol.Download),
    Album(R.string.menu_open_album, Symbol.Album),
    Artist(R.string.menu_open_artist, Symbol.Person),
    Info(R.string.menu_song_info, Symbol.Info),
    Search(R.string.menu_search_lyrics, Symbol.Search),
    Timing(R.string.menu_lyrics_timing, Symbol.History),
}

internal val Track.streamVideoId: String?
    get() = if (!isDownloaded && uri.isYtmSourceFor(id)) id.removePrefix("ytm:") else null

internal fun playerActionGroups(
    track: Track?, theme: PlayerTheme, synced: Boolean, links: PlayerMenuLinks,
    autoPlay: Boolean,
): List<List<PlayerAction>> = listOf(
    buildList {
        add(PlayerAction.Style)
        if (track?.hasVideo == true && theme != PlayerTheme.Video) add(PlayerAction.Video)
    },
    buildList {
        if (track != null && links.canAddToPlaylist) add(PlayerAction.Playlist)
    },
    buildList {
        if (track?.streamVideoId != null && !autoPlay) add(PlayerAction.Radio)
        if (track != null && links.enqueue != null) {
            add(PlayerAction.Next)
            add(PlayerAction.Queue)
        }
        if (track != null && links.openDownloads != null && (track.streamVideoId != null || links.downloaded)) add(PlayerAction.Download)
    },
    buildList {
        if (links.openAlbum != null && !track?.album.isNullOrBlank()) add(PlayerAction.Album)
        if (links.openArtist != null && !track?.artist.isNullOrBlank()) add(PlayerAction.Artist)
        if (track != null) add(PlayerAction.Info)
    },
    buildList {
        if (track != null) {
            add(PlayerAction.Search)
            if (synced) add(PlayerAction.Timing)
        }
    },
).filter { it.isNotEmpty() }

internal fun showExistingDownload(downloaded: Boolean, stage: DownloadStage?) = downloaded || when (stage) {
    DownloadStage.Queued, is DownloadStage.Downloading, DownloadStage.Remuxing, DownloadStage.Completed -> true
    else -> false
}

private val publicVideoId = Regex("[a-zA-Z0-9_-]{11}")

internal fun trackShareText(title: String, artist: String, track: Track?): String = buildString {
    append(listOf(title, artist).filter(String::isNotBlank).joinToString(" — "))
    track?.streamVideoId?.takeIf(publicVideoId::matches)?.let {
        append("\nhttps://music.youtube.com/watch?v=").append(it)
    }
}
