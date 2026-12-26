package com.sonora.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

// The registry's primary key is the saved URI. Never count a directory or a scan flag.
private const val SAVED_URI = "trim(uri, char(9, 10, 11, 12, 13, 32)) <> ''"

/** Written only after the downloader has closed a successfully saved audio file. */
@Entity(tableName = "download_records")
data class DownloadRecord(
    @PrimaryKey val uri: String, val videoId: String, val trackId: String,
    val title: String, val artist: String, val album: String, val durationMs: Long,
    val artworkUri: String?, val mimeType: String?, val folder: String, val completedAt: Long,
) {
    fun indexed(track: Track) = track.copy(id = trackId, uri = uri, isDownloaded = true,
        artworkUri = artworkUri?.takeIf { it.isNotBlank() } ?: track.artworkUri)

    fun track() = Track(trackId, uri, title, artist, album, durationMs, mimeType, artworkUri,
        folder = folder, isDownloaded = true)
}

@Entity(tableName = "ytm_playlist_cache", primaryKeys = ["accountKey", "browseId"])
data class YtmPlaylistCache(
    val accountKey: String, val browseId: String, val title: String, val thumbnail: String?,
    val subtitle: String, val trackCount: Int?, val songsJson: String? = null,
    val updatedAt: Long = 0, val source: String = "YTM",
)

@Dao
abstract class AppCacheDao {
    @Query("SELECT COUNT(*) FROM download_records WHERE $SAVED_URI")
    abstract fun observeDownloadCount(): Flow<Int>
    @Query("SELECT * FROM download_records WHERE $SAVED_URI ORDER BY completedAt DESC")
    abstract fun observeDownloads(): Flow<List<DownloadRecord>>
    @Query("SELECT * FROM tracks WHERE uri IN (SELECT uri FROM download_records WHERE $SAVED_URI)")
    abstract fun observeIndexedDownloads(): Flow<List<TrackEntity>>
    @Query("SELECT id FROM tracks WHERE uri IN (:uris)")
    abstract suspend fun indexedIds(uris: List<String>): List<String>
    @Query("SELECT * FROM download_records WHERE $SAVED_URI") abstract suspend fun downloads(): List<DownloadRecord>
    @Query("SELECT * FROM download_records WHERE videoId = :videoId AND $SAVED_URI ORDER BY completedAt DESC LIMIT 1")
    abstract suspend fun downloadForVideo(videoId: String): DownloadRecord?
    @Query("SELECT * FROM download_records WHERE uri = :uri")
    abstract suspend fun download(uri: String): DownloadRecord?
    @Query("UPDATE tracks SET artworkUri = :art WHERE uri IN (:uris)")
    abstract suspend fun setDownloadArt(uris: List<String>, art: String)
    @Query("UPDATE playback_events SET artworkUri = :art WHERE artworkUri = :old")
    abstract suspend fun replaceHistoryArt(old: String, art: String)
    @Query("SELECT COUNT(*) FROM download_records WHERE artworkUri = :art")
    abstract suspend fun artworkReferences(art: String): Int
    @Upsert abstract suspend fun putDownload(record: DownloadRecord)
    @Query("DELETE FROM download_records WHERE uri = :uri") abstract suspend fun removeDownload(uri: String)
    @Query("SELECT * FROM ytm_playlist_cache WHERE accountKey = :account ORDER BY title COLLATE NOCASE")
    abstract suspend fun playlists(account: String): List<YtmPlaylistCache>
    @Query("SELECT * FROM ytm_playlist_cache WHERE accountKey = :account AND browseId = :id")
    abstract suspend fun playlist(account: String, id: String): YtmPlaylistCache?
    @Upsert abstract suspend fun putPlaylist(row: YtmPlaylistCache)
    @Query("DELETE FROM ytm_playlist_cache WHERE accountKey = :account AND browseId NOT IN (:ids) AND browseId != 'VLLM'")
    protected abstract suspend fun prunePlaylists(account: String, ids: List<String>)
    @Transaction open suspend fun replacePlaylists(account: String, rows: List<YtmPlaylistCache>) {
        require(rows.all { it.accountKey == account })
        val previous = playlists(account).associateBy { it.browseId }
        rows.forEach { row -> putPlaylist(row.copy(songsJson = previous[row.browseId]?.songsJson,
            trackCount = row.trackCount ?: previous[row.browseId]?.trackCount)) }
        prunePlaylists(account, rows.map { it.browseId })
    }
}

/** A directory name or a content:// URI is never evidence that SONORA downloaded a file. */
fun downloadedTracks(tracks: List<Track>, records: List<DownloadRecord>): List<Track> {
    val byUri = tracks.associateBy { it.uri }
    return records.filter { it.uri.isNotBlank() }.distinctBy { it.uri }.map { record ->
        byUri[record.uri]?.let(record::indexed) ?: record.track()
    }
}
