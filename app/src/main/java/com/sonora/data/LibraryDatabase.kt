package com.sonora.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

// The Room row stores one URI. Keep this discriminator private to persisted YTM rows;
// local URIs, playback IDs and the resolver's canonical watch URI are unchanged.
private const val YTM_OMV_SUFFIX = "?type=OMV"

@Entity(tableName="tracks",indices=[Index("folder")])
data class TrackEntity(@PrimaryKey val id: String,val uri: String,val title: String,val artist: String,val album: String,
 val durationMs: Long,val mimeType: String?,val artworkUri: String?,val sampleRate: Int,val bitDepth: Int?,val channelCount: Int,
 val folder: String,val startFrame: Long,val endFrame: Long?,val lyrics: String?,val pictureOffset: Long?,val pictureLength: Int,
 val totalSamples: Long,val fileSize: Long,val albumArtist: String,val trackNumber: Int?,@ColumnInfo(defaultValue="''") val genre: String="",val year: String?=null,val modified: Long=0,val md5: String?=null,val replayGain: String?=null,
 val discNumber: Int?=null,val discTotal: Int?=null,val replayGainAlbum: String?=null,val embeddedLyrics: String?=null,@ColumnInfo(defaultValue="0") val addedAt: Long=0,@ColumnInfo(defaultValue="0") val isDownloaded: Boolean=false) {
 fun track(): Track {
  val video = if (!isDownloaded && uri.endsWith(YTM_OMV_SUFFIX))
   uri.removeSuffix(YTM_OMV_SUFFIX).takeIf { it.isYtmSourceFor(id) } else null
  return Track(id,video ?: uri,title,artist,album,durationMs,mimeType,artworkUri,sampleRate,bitDepth,channelCount,folder,startFrame,endFrame,lyrics ?: embeddedLyrics,pictureOffset,pictureLength,totalSamples,fileSize,albumArtist,trackNumber,genre,year,modified,discNumber,discTotal,replayGain,replayGainAlbum,addedAt,videoUri=video,isDownloaded=isDownloaded)
 }
 companion object {
  fun from(t: Track,modified: Long=t.modified,md5: String?=null,gain: String?=t.replayGainTrack,gainAlbum: String?=t.replayGainAlbum,embeddedLyrics: String?=t.lyrics): TrackEntity {
   val uri = if (t.isYtmMusicVideo()) t.uri + YTM_OMV_SUFFIX else t.uri
   return TrackEntity(t.id,uri,t.title,t.artist,t.album,t.durationMs,t.mimeType,t.artworkUri,t.sampleRate,t.bitDepth,t.channelCount,t.folder,t.startFrame,t.endFrame,t.lyrics,t.pictureOffset,t.pictureLength,t.totalSamples,t.fileSize,t.albumArtist,t.trackNumber,t.genre,t.year,modified,md5,gain,t.discNumber,t.discTotal,gainAlbum,embeddedLyrics,t.addedAt,t.isDownloaded)
  }
 }
}
@DatabaseView("SELECT album AS name, albumArtist AS artist, COUNT(*) AS trackCount FROM tracks GROUP BY album, albumArtist")
data class AlbumEntity(val name: String,val artist: String,val trackCount: Int)
@DatabaseView("SELECT artist AS name, COUNT(*) AS trackCount FROM tracks GROUP BY artist")
data class ArtistEntity(val name: String,val trackCount: Int)
@Entity(tableName="history") data class PlayHistoryEntity(@PrimaryKey val trackId: String,val playCount: Long=0,val totalListenedMs: Long=0,val lastPlayedAt: Long=0)
@Entity(tableName="favorites") data class FavoriteEntity(@PrimaryKey val trackId: String)
@Entity(tableName="playlists") data class PlaylistEntity(@PrimaryKey val id: String,val name: String,val pinned: Boolean=false,val coverUrl: String?=null,val origin: String?=null)
@Entity(tableName="playlist_tracks",primaryKeys=["playlistId","trackId"]) data class PlaylistTrackEntity(val playlistId: String,val trackId: String,val position: Int)
@Entity(tableName="folders") data class ScannedFolderEntity(@PrimaryKey val uri: String,val name: String)
@Entity(tableName="cached_lyrics",primaryKeys=["trackId","providerId"],indices=[Index("trackId")])
data class CachedLyricsEntity(val trackId:String,val providerId:String,val rawLyrics:String,val romajiJson:String,val cachedAt:Long)
@Entity(primaryKeys=["trackId","token"])
data class ReadingOverride(val trackId:String,val token:String,val kana:String)

@Dao interface LibraryDao {
 @Query("SELECT * FROM ReadingOverride WHERE trackId=:id") suspend fun readings(id:String):List<ReadingOverride>
 @Upsert suspend fun saveReading(value:ReadingOverride)
 @Delete suspend fun deleteReading(value:ReadingOverride)
 @Query("SELECT * FROM cached_lyrics WHERE trackId=:trackId AND providerId=:providerId") suspend fun cachedLyrics(trackId:String,providerId:String):CachedLyricsEntity?
 // Discard the auto-matcher's raw text and its romanization together. User files are separate.
 @Query("DELETE FROM cached_lyrics WHERE trackId=:trackId") suspend fun invalidateLyrics(trackId:String)
 @Query("SELECT * FROM tracks WHERE id=:id") suspend fun trackById(id:String):TrackEntity?
 @Query("SELECT * FROM tracks WHERE id IN (:ids)") suspend fun tracksByIds(ids:List<String>):List<TrackEntity>
 @Query("SELECT providerId FROM cached_lyrics WHERE trackId=:id") suspend fun cachedProviderIds(id:String):List<String>
 @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE trackId=:id)") suspend fun isFavorite(id:String):Boolean
 @Transaction suspend fun toggleFavorite(id:String) {
  if(isFavorite(id)) removeFavorite(id) else addFavorite(FavoriteEntity(id))
 }
 @Upsert suspend fun putCachedLyrics(lyrics:CachedLyricsEntity)
 @Query("SELECT * FROM history") fun observeHistory(): Flow<List<PlayHistoryEntity>>
 @Query("SELECT * FROM history") suspend fun allHistory(): List<PlayHistoryEntity>
 @Query("DELETE FROM history") suspend fun clearHistory()
 @Query("DELETE FROM favorites") suspend fun clearFavorites()
 @Query("DELETE FROM playlist_tracks") suspend fun clearPlaylistTracks()
 @Query("DELETE FROM playlists") suspend fun clearPlaylists()
 @Upsert suspend fun putHistory(rows: List<PlayHistoryEntity>)
 @Query("SELECT trackId FROM favorites") fun observeFavorites(): Flow<List<String>>
 @Query("SELECT * FROM playlists ORDER BY pinned DESC,name") fun observePlaylists(): Flow<List<PlaylistEntity>>
 @Query("SELECT * FROM playlists") suspend fun allPlaylists(): List<PlaylistEntity>
 @Query("SELECT * FROM playlist_tracks ORDER BY position") fun observePlaylistTracks(): Flow<List<PlaylistTrackEntity>>
 @Query("SELECT * FROM playlist_tracks") suspend fun allPlaylistTracks(): List<PlaylistTrackEntity>
 @Upsert suspend fun putPlaylistTracks(rows: List<PlaylistTrackEntity>)
 @Query("SELECT trackId FROM favorites") suspend fun allFavorites(): List<String>
 @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun addFavorites(rows: List<FavoriteEntity>)
 @Upsert suspend fun putPlaylist(playlist: PlaylistEntity)
 @Upsert suspend fun putPlaylistTrack(track: PlaylistTrackEntity)
 @Query("DELETE FROM playlist_tracks WHERE playlistId=:id") suspend fun deletePlaylistTracks(id:String)
 @Query("DELETE FROM playlists WHERE id=:id") suspend fun deletePlaylistRow(id:String)
 @Transaction suspend fun deletePlaylist(id:String) { deletePlaylistTracks(id); deletePlaylistRow(id) }
 @Query("DELETE FROM favorites WHERE trackId=:id") suspend fun removeFavorite(id: String)
 @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun addFavorite(favorite: FavoriteEntity)
 @Query("INSERT INTO history(trackId,playCount,totalListenedMs,lastPlayedAt) VALUES(:id,:plays,:listened,:time) ON CONFLICT(trackId) DO UPDATE SET playCount=playCount+:plays,totalListenedMs=totalListenedMs+:listened,lastPlayedAt=:time") suspend fun record(id: String,plays: Long,listened: Long,time: Long)
 @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE") fun observeTracks(): Flow<List<TrackEntity>>
 @Query("SELECT * FROM tracks WHERE instr(lower(title),lower(:query))>0 OR instr(lower(artist),lower(:query))>0 OR instr(lower(album),lower(:query))>0 OR instr(lower(genre),lower(:query))>0 ORDER BY title COLLATE NOCASE")
 fun search(query: String): Flow<List<TrackEntity>>
 @Query("SELECT * FROM AlbumEntity ORDER BY name") fun observeAlbums(): Flow<List<AlbumEntity>>
 @Query("SELECT * FROM ArtistEntity ORDER BY name") fun observeArtists(): Flow<List<ArtistEntity>>
 @Query("SELECT * FROM folders ORDER BY name") fun observeFolders(): Flow<List<ScannedFolderEntity>>
 @Query("SELECT * FROM folders") suspend fun folders(): List<ScannedFolderEntity>
 @Query("SELECT COUNT(*) FROM tracks") suspend fun getTrackCount(): Int
 @Query("SELECT COUNT(*) FROM folders") suspend fun getFolderCount(): Int
 @Query("SELECT * FROM tracks WHERE folder=:folder") suspend fun inFolder(folder: String): List<TrackEntity>
 @Upsert suspend fun put(tracks: List<TrackEntity>)
 @Upsert suspend fun putFolder(folder: ScannedFolderEntity)
 @Query("DELETE FROM folders WHERE uri=:uri") suspend fun removeFolder(uri: String)
 @Query("DELETE FROM tracks WHERE id IN (:ids)") suspend fun remove(ids: List<String>)
}
@Database(entities=[TrackEntity::class,ScannedFolderEntity::class,PlayHistoryEntity::class,FavoriteEntity::class,PlaylistEntity::class,PlaylistTrackEntity::class,com.sonora.data.history.PlaybackHistoryEntity::class,CachedLyricsEntity::class,ReadingOverride::class,ImportedPlaylistEntity::class,ImportedPlaylistTrackEntity::class,DownloadRecord::class,YtmPlaylistCache::class],views=[AlbumEntity::class,ArtistEntity::class],version=13,exportSchema=true)
abstract class LibraryDatabase: RoomDatabase() {
 abstract fun cache(): AppCacheDao
 abstract fun imports(): ImportDao
 abstract fun library(): LibraryDao
 abstract fun history(): com.sonora.data.history.PlaybackHistoryDao
 companion object {
  @Volatile private var instance: LibraryDatabase?=null
  fun get(context: Context)=instance ?: synchronized(this) {instance ?: Room.databaseBuilder(context.applicationContext,LibraryDatabase::class.java,"sonora-library.db").addMigrations(*MIGRATIONS).build().also {instance=it}}

  val MIGRATIONS = arrayOf<androidx.room.migration.Migration>(object: androidx.room.migration.Migration(1,2) {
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
  },object: androidx.room.migration.Migration(3,4) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE tracks ADD COLUMN discNumber INTEGER")
    db.execSQL("ALTER TABLE tracks ADD COLUMN discTotal INTEGER")
    db.execSQL("ALTER TABLE tracks ADD COLUMN replayGainAlbum TEXT")
    db.execSQL("ALTER TABLE tracks ADD COLUMN embeddedLyrics TEXT")
   }
  },object: androidx.room.migration.Migration(4,5) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE tracks ADD COLUMN addedAt INTEGER NOT NULL DEFAULT 0")
   }
  },object: androidx.room.migration.Migration(5,6) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("CREATE TABLE IF NOT EXISTS cached_lyrics (trackId TEXT NOT NULL, providerId TEXT NOT NULL, rawLyrics TEXT NOT NULL, romajiJson TEXT NOT NULL, cachedAt INTEGER NOT NULL, PRIMARY KEY(trackId,providerId))")
    db.execSQL("CREATE INDEX IF NOT EXISTS index_cached_lyrics_trackId ON cached_lyrics(trackId)")
   }
  },object: androidx.room.migration.Migration(6,7) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("CREATE TABLE ReadingOverride (trackId TEXT NOT NULL, token TEXT NOT NULL, kana TEXT NOT NULL, PRIMARY KEY(trackId,token))")
   }
  },object: androidx.room.migration.Migration(7,8) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("""CREATE TABLE IF NOT EXISTS imported_playlists (
  playlist_id TEXT NOT NULL PRIMARY KEY,
  source_url TEXT NOT NULL,
  title TEXT NOT NULL,
  cover_url TEXT,
  track_count INTEGER NOT NULL,
  imported_at_epoch_ms INTEGER NOT NULL,
  last_resolution_pass_at_epoch_ms INTEGER
)""")
    db.execSQL("""CREATE TABLE IF NOT EXISTS imported_playlist_tracks (
  id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  playlist_id TEXT NOT NULL,
  position_index INTEGER NOT NULL,
  title TEXT NOT NULL,
  artist TEXT NOT NULL,
  album TEXT,
  duration_ms INTEGER NOT NULL,
  isrc TEXT,
  artwork_url TEXT,
  normalized_key TEXT NOT NULL,
  resolved_origin TEXT,
  resolved_target_id TEXT,
  resolved_at_epoch_ms INTEGER,
  resolution_trace TEXT,
  FOREIGN KEY(playlist_id) REFERENCES imported_playlists(playlist_id) ON DELETE CASCADE
)""")
    db.execSQL("""CREATE UNIQUE INDEX IF NOT EXISTS idx_playlist_position ON imported_playlist_tracks(playlist_id, position_index)""")
    db.execSQL("""CREATE INDEX IF NOT EXISTS idx_normalized_key ON imported_playlist_tracks(normalized_key)""")
    db.execSQL("""CREATE INDEX IF NOT EXISTS idx_playlist_id ON imported_playlist_tracks(playlist_id)""")
   }
  },object: androidx.room.migration.Migration(8,9) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    // Streamed-track snapshots so Replay can count songs that never enter
    // the local library (YouTube Music, addons, Drive links).
    db.execSQL("ALTER TABLE playback_events ADD COLUMN title TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE playback_events ADD COLUMN artist TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE playback_events ADD COLUMN album TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE playback_events ADD COLUMN artworkUri TEXT")
   }
  },object: androidx.room.migration.Migration(9,10) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    // Every folder operation (scan, removal, per-folder counts) queries by folder.
    db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_folder ON tracks(folder)")
   }
  },object: androidx.room.migration.Migration(10,11) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE tracks ADD COLUMN isDownloaded INTEGER NOT NULL DEFAULT 0")
   }
  },object: androidx.room.migration.Migration(11,12) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("CREATE TABLE IF NOT EXISTS download_records (uri TEXT NOT NULL PRIMARY KEY, videoId TEXT NOT NULL, trackId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, durationMs INTEGER NOT NULL, artworkUri TEXT, mimeType TEXT, folder TEXT NOT NULL, completedAt INTEGER NOT NULL)")
    db.execSQL("CREATE TABLE IF NOT EXISTS ytm_playlist_cache (accountKey TEXT NOT NULL, browseId TEXT NOT NULL, title TEXT NOT NULL, thumbnail TEXT, subtitle TEXT NOT NULL, trackCount INTEGER, songsJson TEXT, updatedAt INTEGER NOT NULL, source TEXT NOT NULL, PRIMARY KEY(accountKey,browseId))")
    db.execSQL("ALTER TABLE playlists ADD COLUMN coverUrl TEXT")
    db.execSQL("ALTER TABLE playlists ADD COLUMN origin TEXT")
    // Completed WorkManager output URIs are recovered into the registry at launch.
    db.execSQL("UPDATE tracks SET isDownloaded = 0")
   }
  },object: androidx.room.migration.Migration(12,13) {
   override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE playback_events ADD COLUMN genre TEXT NOT NULL DEFAULT ''")
    db.execSQL("""UPDATE playback_events SET genre = COALESCE(
       (SELECT genre FROM tracks WHERE tracks.id = playback_events.trackId), '')""")
   }
  })
 }
}
