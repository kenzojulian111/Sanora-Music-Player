package com.sonora.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "imported_playlists")
data class ImportedPlaylistEntity(
    @PrimaryKey @ColumnInfo(name = "playlist_id") val playlistId: String,
    @ColumnInfo(name = "source_url") val sourceUrl: String,
    val title: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String? = null,
    @ColumnInfo(name = "track_count") val trackCount: Int,
    @ColumnInfo(name = "imported_at_epoch_ms") val importedAtEpochMs: Long,
    @ColumnInfo(name = "last_resolution_pass_at_epoch_ms") val lastResolutionPassAtEpochMs: Long? = null,
)

@Entity(
    tableName = "imported_playlist_tracks",
    foreignKeys = [ForeignKey(
        entity = ImportedPlaylistEntity::class,
        parentColumns = ["playlist_id"], childColumns = ["playlist_id"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [
        Index(value = ["playlist_id", "position_index"], unique = true, name = "idx_playlist_position"),
        Index(value = ["normalized_key"], name = "idx_normalized_key"),
        Index(value = ["playlist_id"], name = "idx_playlist_id"),
    ],
)
data class ImportedPlaylistTrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "playlist_id") val playlistId: String,
    @ColumnInfo(name = "position_index") val positionIndex: Int,
    val title: String,
    val artist: String,
    val album: String? = null,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    val isrc: String? = null,
    @ColumnInfo(name = "artwork_url") val artworkUrl: String? = null,
    @ColumnInfo(name = "normalized_key") val normalizedKey: String,
    @ColumnInfo(name = "resolved_origin") val resolvedOrigin: String? = null,
    @ColumnInfo(name = "resolved_target_id") val resolvedTargetId: String? = null,
    @ColumnInfo(name = "resolved_at_epoch_ms") val resolvedAtEpochMs: Long? = null,
    @ColumnInfo(name = "resolution_trace") val resolutionTrace: String? = null,
)

@Dao
abstract class ImportDao {
    @Query("SELECT * FROM imported_playlists ORDER BY imported_at_epoch_ms DESC, playlist_id")
    abstract fun observePlaylists(): Flow<List<ImportedPlaylistEntity>>

    @Query("SELECT * FROM imported_playlist_tracks WHERE playlist_id = :playlistId ORDER BY position_index")
    abstract fun observeTracks(playlistId: String): Flow<List<ImportedPlaylistTrackEntity>>

    @Transaction
    open suspend fun replace(playlist: ImportedPlaylistEntity, tracks: List<ImportedPlaylistTrackEntity>) {
        require(tracks.all { it.playlistId == playlist.playlistId })
        // Replacing the parent cascades deletion of its previous tracks.
        insertPlaylist(playlist)
        insertTracks(tracks)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertPlaylist(playlist: ImportedPlaylistEntity)

    @Insert
    protected abstract suspend fun insertTracks(tracks: List<ImportedPlaylistTrackEntity>)

    @Update
    abstract suspend fun update(track: ImportedPlaylistTrackEntity)
}
