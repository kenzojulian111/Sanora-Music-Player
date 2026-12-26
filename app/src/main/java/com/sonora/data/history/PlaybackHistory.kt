package com.sonora.data.history

import androidx.room.*
import com.sonora.data.Track
import com.sonora.ui.library.hasCover
import kotlinx.coroutines.flow.Flow
import java.time.*

@Entity(tableName="playback_events",indices=[Index("playedAtEpochMs"),Index("trackId")])
data class PlaybackHistoryEntity(@PrimaryKey val eventId: String,val trackId: String,val playedAtEpochMs: Long,
 val listenedDurationMs: Long,val hourOfDay: Int,val dateKey: String,
 // Snapshot of the played track, so streamed songs (YouTube Music, addons,
 // Drive) count in Replay even though they are not in the local library.
 val title: String="",val artist: String="",val album: String="",val artworkUri: String?=null,
 @ColumnInfo(defaultValue="''") val genre: String="")
@Dao interface PlaybackHistoryDao {
 @Query("""SELECT DISTINCT CAST(strftime('%Y', e.playedAtEpochMs / 1000, 'unixepoch', 'localtime') AS INTEGER) AS y
 FROM playback_events e LEFT JOIN tracks t ON t.id=e.trackId
 WHERE e.listenedDurationMs > 0 AND (ifnull(t.durationMs,0)<=0 OR
 e.listenedDurationMs >= min(30000,(t.durationMs+1)/2)) ORDER BY y DESC""")
 fun observeReplayYears(): Flow<List<Int>>
 @Query("SELECT MIN(playedAtEpochMs) FROM playback_events WHERE listenedDurationMs > 0")
 fun observeFirstPlay(): Flow<Long?>
 @Query("SELECT * FROM playback_events WHERE playedAtEpochMs >= :since ORDER BY playedAtEpochMs DESC")
 fun observe(since: Long): Flow<List<PlaybackHistoryEntity>>
 @Query("SELECT * FROM playback_events WHERE playedAtEpochMs >= :since AND playedAtEpochMs < :until ORDER BY playedAtEpochMs DESC, eventId")
 fun observeWindow(since: Long, until: Long): Flow<List<PlaybackHistoryEntity>>
 @Query("SELECT * FROM playback_events ORDER BY playedAtEpochMs DESC") suspend fun allEvents(): List<PlaybackHistoryEntity>
 @Query("DELETE FROM playback_events") suspend fun clearEvents()
 @Upsert suspend fun putAll(events: List<PlaybackHistoryEntity>)
 @Upsert suspend fun put(event: PlaybackHistoryEntity)
}
/** Half-open local calendar windows. Add days before converting to instants to respect DST. */
data class ReplayRange(val year: Int?, val period: Period = if (year == null) Period.Lifetime else Period.Yearly) {
 enum class Period { Weekly, Monthly, Yearly, Lifetime }
 val label: String get() = period.name
 val subtitle: String get() = when (period) {
  Period.Yearly -> "REPLAY'" + year.toString().takeLast(2)
  Period.Monthly -> "This month"
  Period.Weekly -> "This week"
  Period.Lifetime -> "All time"
 }
 private fun start(now: ZonedDateTime): LocalDate = when (period) {
  Period.Weekly -> now.toLocalDate().with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
  Period.Monthly -> now.toLocalDate().withDayOfMonth(1)
  Period.Yearly -> LocalDate.of(requireNotNull(year), 1, 1)
  Period.Lifetime -> LocalDate.ofEpochDay(0)
 }
 fun since(now: ZonedDateTime=ZonedDateTime.now()): Long =
  if (period == Period.Lifetime) 0 else start(now).atStartOfDay(now.zone).toInstant().toEpochMilli()
 fun until(now: ZonedDateTime=ZonedDateTime.now()): Long {
  val end = when (period) {
   Period.Weekly -> start(now).plusWeeks(1)
   Period.Monthly -> start(now).plusMonths(1)
   Period.Yearly -> start(now).plusYears(1)
   Period.Lifetime -> return Long.MAX_VALUE
  }
  return end.atStartOfDay(now.zone).toInstant().toEpochMilli()
 }
 companion object {
  val Weekly = ReplayRange(null, Period.Weekly)
  val Monthly = ReplayRange(null, Period.Monthly)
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
 val longestStreakDays: Int=0,val hourlyListeningMs: List<Long> = emptyList(),val firstPlayedAt: Long?=null, val profile: ReplayProfile = ReplayProfile())

object ReplayAnalytics {
 private class Total(val name: String, val subtitle: String, var track: Track?) {
  var ms = 0L
  var plays = 0
  fun add(amount: Long) { ms += amount; plays++ }
  fun rank() = ReplayRank(name, subtitle, ms, plays, track)
 }
 private fun Map<*, Total>.top() = values.sortedWith(compareByDescending<Total> { it.plays }
  .thenByDescending { it.ms }.thenBy { it.name }.thenBy { it.track?.id }).take(5).map { it.rank() }

 fun calculate(events: List<PlaybackHistoryEntity>,tracks: List<Track>, year: Int = Year.now().value): ReplaySummary {
  if (events.isEmpty()) return ReplaySummary()
  val byId = tracks.associateBy { it.id }
  val songs = mutableMapOf<String,Total>()
  val artists = mutableMapOf<String,Total>()
  val albums = mutableMapOf<Pair<String,String>,Total>()
  val genres = mutableMapOf<String,Total>()
  val profile = ProfileCounter(year)
  val hours = LongArray(24)
  val days = mutableMapOf<String,Long>()
  val codecs = mutableMapOf<String,Int>()
  var first: Long? = null
  var listened = 0L
  var plays = 0
  var classified = 0
  var streamed = 0
  var flac = 0
  var hiRes = 0
  for (event in events) {
   val ms = event.listenedDurationMs
   val local = byId[event.trackId]
   // New events already passed the recorder gate. Old snapshots without track length
   // can be valid short songs, so only apply the duration gate when length is known.
   if (ms <= 0 || (local != null && local.durationMs > 0 && ms < playThreshold(local.durationMs))) continue
   profile.add(event, local)
   listened += ms
   plays++
   first = minOf(first ?: Long.MAX_VALUE, event.playedAtEpochMs)
   if (event.hourOfDay in hours.indices) hours[event.hourOfDay] += ms
   if (event.dateKey.isNotBlank()) days[event.dateKey] = (days[event.dateKey] ?: 0) + ms
   val t = local ?: event.streamedTrack() ?: continue
   classified++
   val streamedTrack = t.folder == "Streamed"
   if (streamedTrack) streamed++ else if (t.mimeType?.contains("flac", true) == true) flac++
   if ((t.bitDepth ?: 0) >= 24) hiRes++
   t.mimeType?.substringAfter('/')?.uppercase()?.let { codecs[it] = (codecs[it] ?: 0) + 1 }
   val artist = t.artist.tag()
   val album = t.album.tag()
   val albumArtist = t.albumArtist.trim().ifBlank { artist }
   val genre = event.genre.tag().ifBlank { t.genre.tag() }
    // Keep the first covered track seen for a group: the first play's snapshot
    // may lack artwork while a later play of the same artist/album has it.
    fun Total.upgrade(candidate: Track) {
     val current = track
     if ((current == null || !current.hasCover()) && candidate.hasCover()) track = candidate
    }
    val songTotal = songs.getOrPut(t.id) { Total(t.title.tag().ifBlank { "Unknown title" }, artist.ifBlank { "Unknown artist" }, t) }
    songTotal.upgrade(t); songTotal.add(ms)
    if (artist.isNotBlank() && !artist.equals("Unknown artist",true)) {
     val artistTotal = artists.getOrPut(artist.lowercase()) { Total(artist,"",t) }
     artistTotal.upgrade(t); artistTotal.add(ms)
    }
    if (album.isNotBlank() && !album.equals("Unknown album",true)) {
     val albumTotal = albums.getOrPut(album.lowercase() to albumArtist.lowercase()) { Total(album,albumArtist,t) }
     albumTotal.upgrade(t); albumTotal.add(ms)
    }
   if (genre.isNotBlank() && !genre.equals("Unknown genre",true))
    genres.getOrPut(genre.lowercase()) { Total(genre,"",t) }.add(ms)
  }
  val dates = days.keys.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.sorted()
  var streak = 0
  var longest = 0
  dates.forEachIndexed { i, date ->
   streak = if (i > 0 && dates[i-1].plusDays(1) == date) streak + 1 else 1
   longest = maxOf(longest,streak)
  }
  val peak = days.maxByOrNull { it.value }
  return ReplaySummary(listenedMs=listened, plays=plays, songs=songs.top(), artists=artists.top(),
   albums=albums.top(), genres=genres.top(), distinctSongs=songs.size, distinctArtists=artists.size,
   distinctAlbums=albums.size, peakHour=hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it]>0 },
   peakDay=peak?.key, peakDayMs=peak?.value ?: 0, classifiedPlays=classified, streamedPlays=streamed,
   localFlacPlays=flac, hiResPlays=hiRes, topCodec=codecs.maxByOrNull {it.value}?.key,
   longestStreakDays=longest, hourlyListeningMs=hours.toList(), firstPlayedAt=first, profile=profile.finish(plays))
 }
}
/** Rebuilds the played track from the event snapshot when it is not in the local library. */
fun PlaybackHistoryEntity.streamedTrack(): Track? =
 if (title.isBlank()) null
 else Track(trackId, "", title, artist.ifBlank { "Unknown artist" }, album, 0, null, artworkUri,
  folder = "Streamed", genre = genre)

private fun playThreshold(totalDurationMs: Long, threshold: Long=30_000L) =
 if (totalDurationMs > 0) minOf(threshold, totalDurationMs / 2 + totalDurationMs % 2) else threshold

/** A play starts on audible progress, never on a queue selection. Checkpoint one row per play. */
class MeaningfulPlayAccumulator(private val thresholdMs: Long=30_000, private val checkpointMs: Long=0) {
 var trackId: String?=null;private set
 var eventId: String="";private set
 var startedAt: Long=0;private set
 var durationMs: Long=0;private set
 var persistedMs: Long=0;private set
 private var trackDurationMs: Long=0
 fun begin(id: String,time: Long,totalDurationMs: Long=0) {
  trackId=id; startedAt=time; durationMs=0; persistedMs=0; trackDurationMs=totalDurationMs
  eventId=java.util.UUID.randomUUID().toString()
 }
 fun add(id: String,ms: Long,time: Long,totalDurationMs: Long=0): Pair<PlaybackHistoryEntity,Long>? {
  if (trackId!=id) begin(id,time,totalDurationMs)
  else if (trackDurationMs<=0 && totalDurationMs>0) trackDurationMs=totalDurationMs
  durationMs+=ms.coerceAtLeast(0)
  if (persistedMs > 0 && durationMs - persistedMs < checkpointMs) return null
  return flush()
 }
 fun flush(): Pair<PlaybackHistoryEntity,Long>? {
  val id=trackId ?: return null
  if (durationMs <= persistedMs || durationMs < playThreshold(trackDurationMs, thresholdMs)) return null
  val at=Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault())
  val delta=durationMs-persistedMs; persistedMs=durationMs
  return PlaybackHistoryEntity(eventId,id,startedAt,durationMs,at.hour,at.toLocalDate().toString()) to delta
 }
}

/** Polling can be faster than decoder progress. Count a whole continuous run, not the minimum
 * of each individual sample. Elapsed time caps forward jumps; seeks and pauses reset the anchor. */
internal class ListeningClock {
 private var started = 0L
 private var anchor = 0L
 private var credited = 0L
 private var previous = 0L
 private var seek = 0L
 private var active = false
 fun stop() { active = false }
 fun sample(now: Long, position: Long, generation: Long): Long {
  if (!active || generation != seek || position < previous) {
   started=now; anchor=position; credited=0; seek=generation; active=true
  } else if (position == previous) return 0
  previous=position
  val elapsed=minOf(position-anchor, now-started).coerceAtLeast(0L)
  val delta=(elapsed-credited).coerceAtLeast(0L)
  credited+=delta
  return delta
 }
}
fun durationLabel(ms: Long): String {
 val minutes=ms.coerceAtLeast(0)/60000
 return if(minutes>=60) "${minutes/60}h ${minutes%60}m" else "${minutes}m"
}
