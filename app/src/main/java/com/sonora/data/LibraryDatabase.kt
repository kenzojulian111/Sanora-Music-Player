package com.sonora.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName="tracks")
data class TrackEntity(@PrimaryKey val id: String,val uri: String,val title: String,val artist: String,val album: String,
 val durationMs: Long,val mimeType: String?,val artworkUri: String?,val sampleRate: Int,val bitDepth: Int?,val channelCount: Int,
 val folder: String,val startFrame: Long,val endFrame: Long?,val lyrics: String?,val pictureOffset: Long?,val pictureLength: Int,
 val totalSamples: Long,val fileSize: Long,val albumArtist: String,val trackNumber: Int?,@ColumnInfo(defaultValue="''") val genre: String="",val year: String?=null,val modified: Long=0,val md5: String?=null,val replayGain: String?=null) {
 fun track()=Track(id,uri,title,artist,album,durationMs,mimeType,artworkUri,sampleRate,bitDepth,channelCount,folder,startFrame,endFrame,lyrics,pictureOffset,pictureLength,totalSamples,fileSize,albumArtist,trackNumber,genre,year)
 companion object { fun from(t: Track,modified: Long=0,md5: String?=null,gain: String?=null)=TrackEntity(t.id,t.uri,t.title,t.artist,t.album,t.durationMs,t.mimeType,t.artworkUri,t.sampleRate,t.bitDepth,t.channelCount,t.folder,t.startFrame,t.endFrame,t.lyrics,t.pictureOffset,t.pictureLength,t.totalSamples,t.fileSize,t.albumArtist,t.trackNumber,t.genre,t.year,modified,md5,gain) }
}
@DatabaseView("SELECT album AS name, albumArtist AS artist, COUNT(*) AS trackCount FROM tracks GROUP BY album, albumArtist")
data class AlbumEntity(val name: String,val artist: String,val trackCount: Int)
@DatabaseView("SELECT artist AS name, COUNT(*) AS trackCount FROM tracks GROUP BY artist")
data class ArtistEntity(val name: String,val trackCount: Int)
@Entity(tableName="history") data class PlayHistoryEntity(@PrimaryKey val trackId: String,val playCount: Long=0,val totalListenedMs: Long=0,val lastPlayedAt: Long=0)
@Entity(tableName="favorites") data class FavoriteEntity(@PrimaryKey val trackId: String)
@Entity(tableName="playlists") data class PlaylistEntity(@PrimaryKey val id: String,val name: String,val pinned: Boolean=false)
@Entity(tableName="playlist_tracks",primaryKeys=["playlistId","trackId"]) data class PlaylistTrackEntity(val playlistId: String,val trackId: String,val position: Int)
@Entity(tableName="folders") data class ScannedFolderEntity(@PrimaryKey val uri: String,val name: String)
@Dao interface LibraryDao {
 @Query("SELECT * FROM history") fun observeHistory(): Flow<List<PlayHistoryEntity>>
 @Query("SELECT trackId FROM favorites") fun observeFavorites(): Flow<List<String>>
 @Query("SELECT * FROM playlists ORDER BY pinned DESC,name") fun observePlaylists(): Flow<List<PlaylistEntity>>
 @Query("SELECT * FROM playlist_tracks ORDER BY position") fun observePlaylistTracks(): Flow<List<PlaylistTrackEntity>>
 @Upsert suspend fun putPlaylist(playlist: PlaylistEntity)
 @Upsert suspend fun putPlaylistTrack(track: PlaylistTrackEntity)
 @Query("DELETE FROM favorites WHERE trackId=:id") suspend fun removeFavorite(id: String)
 @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun addFavorite(favorite: FavoriteEntity)
 @Query("INSERT INTO history(trackId,playCount,totalListenedMs,lastPlayedAt) VALUES(:id,:plays,:listened,:time) ON CONFLICT(trackId) DO UPDATE SET playCount=playCount+:plays,totalListenedMs=totalListenedMs+:listened,lastPlayedAt=:time") suspend fun record(id: String,plays: Long,listened: Long,time: Long)
 @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE") fun observeTracks(): Flow<List<TrackEntity>>
 @Query("SELECT * FROM AlbumEntity ORDER BY name") fun observeAlbums(): Flow<List<AlbumEntity>>
 @Query("SELECT * FROM ArtistEntity ORDER BY name") fun observeArtists(): Flow<List<ArtistEntity>>
 @Query("SELECT * FROM folders ORDER BY name") fun observeFolders(): Flow<List<ScannedFolderEntity>>
 @Query("SELECT * FROM folders") suspend fun folders(): List<ScannedFolderEntity>
 @Query("SELECT * FROM tracks WHERE folder=:folder") suspend fun inFolder(folder: String): List<TrackEntity>
 @Upsert suspend fun put(tracks: List<TrackEntity>)
 @Upsert suspend fun putFolder(folder: ScannedFolderEntity)
 @Query("DELETE FROM tracks WHERE id IN (:ids)") suspend fun remove(ids: List<String>)
}
@Database(entities=[TrackEntity::class,ScannedFolderEntity::class,PlayHistoryEntity::class,FavoriteEntity::class,PlaylistEntity::class,PlaylistTrackEntity::class,com.sonora.data.history.PlaybackHistoryEntity::class],views=[AlbumEntity::class,ArtistEntity::class],version=3,exportSchema=true)
abstract class LibraryDatabase: RoomDatabase() {
 abstract fun library(): LibraryDao
 abstract fun history(): com.sonora.data.history.PlaybackHistoryDao
 companion object {
  @Volatile private var instance: LibraryDatabase?=null
  fun get(context: Context)=instance ?: synchronized(this) {instance ?: Room.databaseBuilder(context.applicationContext,LibraryDatabase::class.java,"sonora-library.db").addMigrations(object: androidx.room.migration.Migration(1,2) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("CREATE TABLE IF NOT EXISTS history (trackId TEXT NOT NULL PRIMARY KEY, playCount INTEGER NOT NULL, totalListenedMs INTEGER NOT NULL, lastPlayedAt INTEGER NOT NULL)")
    db.execSQL("CREATE TABLE IF NOT EXISTS favorites (trackId TEXT NOT NULL PRIMARY KEY)")
    db.execSQL("CREATE TABLE IF NOT EXISTS playlists (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, pinned INTEGER NOT NULL)")
    db.execSQL("CREATE TABLE IF NOT EXISTS playlist_tracks (playlistId TEXT NOT NULL, trackId TEXT NOT NULL, position INTEGER NOT NULL, PRIMARY KEY(playlistId,trackId))")
   }
  },object: androidx.room.migration.Migration(2,3) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE tracks ADD COLUMN genre TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE tracks ADD COLUMN year TEXT")
    db.execSQL("CREATE TABLE IF NOT EXISTS playback_events (eventId TEXT NOT NULL PRIMARY KEY,trackId TEXT NOT NULL,playedAtEpochMs INTEGER NOT NULL,listenedDurationMs INTEGER NOT NULL,hourOfDay INTEGER NOT NULL,dateKey TEXT NOT NULL)")
    db.execSQL("CREATE INDEX IF NOT EXISTS index_playback_events_playedAtEpochMs ON playback_events(playedAtEpochMs)")
    db.execSQL("CREATE INDEX IF NOT EXISTS index_playback_events_trackId ON playback_events(trackId)")
   }
  }).build().also {instance=it}}
 }
}
