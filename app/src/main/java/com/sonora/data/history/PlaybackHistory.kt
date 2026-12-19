package com.sonora.data.history

import androidx.room.*
import com.sonora.data.Track
import kotlinx.coroutines.flow.Flow
import java.time.*

@Entity(tableName="playback_events",indices=[Index("playedAtEpochMs"),Index("trackId")])
data class PlaybackHistoryEntity(@PrimaryKey val eventId: String,val trackId: String,val playedAtEpochMs: Long,
 val listenedDurationMs: Long,val hourOfDay: Int,val dateKey: String,
 // Snapshot of the played track, so streamed songs (YouTube Music, addons,
 // Drive) count in Replay even though they are not in the local library.
 val title: String="",val artist: String="",val album: String="",val artworkUri: String?=null)
@Dao interface PlaybackHistoryDao {
 @Query("SELECT * FROM playback_events WHERE playedAtEpochMs >= :since ORDER BY playedAtEpochMs DESC")
 fun observe(since: Long): Flow<List<PlaybackHistoryEntity>>
 @Query("SELECT * FROM playback_events WHERE playedAtEpochMs >= :since AND playedAtEpochMs < :until ORDER BY playedAtEpochMs DESC")
 fun observeWindow(since: Long, until: Long): Flow<List<PlaybackHistoryEntity>>
 @Query("SELECT * FROM playback_events ORDER BY playedAtEpochMs DESC") suspend fun allEvents(): List<PlaybackHistoryEntity>
 @Upsert suspend fun putAll(events: List<PlaybackHistoryEntity>)
 @Upsert suspend fun put(event: PlaybackHistoryEntity)
}
/** Calendar years are local-midnight windows with an exclusive upper bound. */
data class ReplayRange(val year: Int?) {
 val label: String get() = year?.toString() ?: "All-Time"
 val subtitle: String get() = year?.let { "REPLAY'${it.toString().takeLast(2)}" } ?: "All-Time"
 fun since(now: ZonedDateTime=ZonedDateTime.now()): Long = year?.let {
  LocalDate.of(it,1,1).atStartOfDay(now.zone).toInstant().toEpochMilli()
 } ?: 0
 fun until(now: ZonedDateTime=ZonedDateTime.now()): Long = year?.let {
  LocalDate.of(it+1,1,1).atStartOfDay(now.zone).toInstant().toEpochMilli()
 } ?: Long.MAX_VALUE
 companion object {
  val Yearly: ReplayRange get() = ReplayRange(Year.now().value)
  val Lifetime = ReplayRange(null)
 }
}
data class ReplayRank(val name: String,val subtitle: String,val listenedMs: Long,val plays: Int,val track: Track?)
data class ReplaySummary(val listenedMs: Long=0,val plays: Int=0,val songs: List<ReplayRank> = emptyList(),
 val artists: List<ReplayRank> = emptyList(),val albums: List<ReplayRank> = emptyList(),val genres: List<ReplayRank> = emptyList(),
 val distinctSongs: Int=0,val distinctArtists: Int=0,val distinctAlbums: Int=0,val peakHour: Int?=null,
 val peakDay: String?=null,val peakDayMs: Long=0,
 val classifiedPlays: Int=0,val streamedPlays: Int=0,val localFlacPlays: Int=0,val hiResPlays: Int=0,val topCodec: String?=null,
 val longestStreakDays: Int=0,val hourlyListeningMs: List<Long> = emptyList())
object ReplayAnalytics {
 fun calculate(events: List<PlaybackHistoryEntity>,tracks: List<Track>): ReplaySummary {
  val byId=tracks.associateBy {it.id}
  val known=events.mapNotNull {e -> (byId[e.trackId] ?: e.streamedTrack())?.let {e to it}}
  fun ranks(key: (Track)->String,subtitle: (Track)->String): List<ReplayRank> = known.groupBy {key(it.second)}.map { (name,items) ->
   ReplayRank(name,subtitle(items.first().second),items.sumOf {it.first.listenedDurationMs},items.size,items.first().second)
  }.sortedWith(compareByDescending<ReplayRank> {it.plays}.thenByDescending {it.listenedMs}.thenBy {it.name}).take(5)
  val songRanks=known.groupBy {it.second.id}.values.map {items -> val t=items.first().second;ReplayRank(t.title,t.artist,items.sumOf {it.first.listenedDurationMs},items.size,t)}
   .sortedWith(compareByDescending<ReplayRank> {it.plays}.thenByDescending {it.listenedMs}.thenBy {it.name}).take(5)
  val hours=events.groupBy {it.hourOfDay}.mapValues {it.value.sumOf {e -> e.listenedDurationMs}}
  val days=events.groupBy {it.dateKey}.mapValues {it.value.sumOf {e -> e.listenedDurationMs}}
  val peakDay=days.maxByOrNull {it.value}
  val dates=days.keys.mapNotNull {runCatching {LocalDate.parse(it)}.getOrNull()}.distinct().sorted()
  var longestStreak=0
  var currentStreak=0
  var previousDate: LocalDate?=null
  dates.forEach {date ->
   currentStreak=if(previousDate?.plusDays(1)==date) currentStreak+1 else 1
   longestStreak=maxOf(longestStreak,currentStreak)
   previousDate=date
  }
  val streamedPlays=known.count {it.second.folder == "Streamed"}
  val localFlacPlays=known.count {it.second.folder != "Streamed" && it.second.mimeType?.contains("flac",true)==true}
  val hiResPlays=known.count {(it.second.bitDepth ?: 0) >= 24}
  val topCodec=known.mapNotNull {it.second.mimeType?.substringAfter('/')?.uppercase()}
   .groupingBy {it}.eachCount().maxByOrNull {it.value}?.key
  return ReplaySummary(events.sumOf {it.listenedDurationMs},events.size,songRanks,
   ranks({it.artist},{"Artist"}),ranks({it.album},{it.artist}),ranks({it.genre.ifBlank {"Unknown genre"}},{"Genre"}),
   known.map {it.second.id}.distinct().size,known.map {it.second.artist}.distinct().size,known.map {it.second.album}.distinct().size,
   hours.maxByOrNull {it.value}?.key,peakDay?.key,peakDay?.value ?: 0,
   known.size,streamedPlays,localFlacPlays,hiResPlays,topCodec,
   longestStreak,(0..23).map {hours[it] ?: 0L})
 }
}
/** Rebuilds the played track from the event snapshot when it is not in the local library. */
fun PlaybackHistoryEntity.streamedTrack(): Track? =
 if (title.isBlank()) null
 else Track(trackId, "", title, artist.ifBlank { "Unknown artist" }, album, 0, null, artworkUri, folder = "Streamed")

/**
 * One event per meaningful listening session (spec §7): a play counts only
 * after >= 30 s elapsed or >= 50% of the track duration, whichever is
 * shorter. Unknown durations use the plain 30 s threshold.
 */
class MeaningfulPlayAccumulator(private val thresholdMs: Long=30000) {
 var trackId: String?=null;private set
 var eventId: String="";private set
 var startedAt: Long=0;private set
 var durationMs: Long=0;private set
 var persistedMs: Long=0;private set
 private var trackDurationMs: Long=0
 private var effectiveThresholdMs: Long=thresholdMs
 private fun resolveThreshold() {
  effectiveThresholdMs = if (trackDurationMs > 0) minOf(thresholdMs, trackDurationMs / 2) else thresholdMs
 }
 fun begin(id: String,time: Long,totalDurationMs: Long=0) {trackId=id;startedAt=time;durationMs=0;persistedMs=0;trackDurationMs=totalDurationMs;resolveThreshold();eventId=java.util.UUID.randomUUID().toString()}
 fun add(id: String,ms: Long,time: Long,totalDurationMs: Long=0): Pair<PlaybackHistoryEntity,Long>? {
  if(trackId!=id) begin(id,time,totalDurationMs)
  else if(trackDurationMs<=0 && totalDurationMs>0) {trackDurationMs=totalDurationMs;resolveThreshold()}
  durationMs+=ms.coerceAtLeast(0)
  if(durationMs<effectiveThresholdMs) return null
  val at=Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault())
  val delta=durationMs-persistedMs;persistedMs=durationMs
  return PlaybackHistoryEntity(eventId,id,startedAt,durationMs,at.hour,at.toLocalDate().toString()) to delta
 }
}
fun durationLabel(ms: Long): String {
 val minutes=ms.coerceAtLeast(0)/60000
 return if(minutes>=60) "${minutes/60}h ${minutes%60}m" else "${minutes}m"
}
