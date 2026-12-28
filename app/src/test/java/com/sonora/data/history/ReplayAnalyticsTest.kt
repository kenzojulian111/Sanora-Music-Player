package com.sonora.data.history

import com.sonora.data.Track
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ReplayAnalyticsTest {
 private fun event(id: String,time: Long,ms: Long,hour: Int,day: String)=PlaybackHistoryEntity("$id-$time",id,time,ms,hour,day)
 private val tracks=listOf(Track("a","file:a","Alpha","Artist A","Album A",1000,"audio/flac",null,genre="Jazz"),Track("b","file:b","Beta","Artist B","Album B",1000,"audio/flac",null,genre="Jazz"))
 @Test fun ranksLocalHistoryAndPattern() {
  val result=ReplayAnalytics.calculate(listOf(event("a",1,60000,20,"2026-01-01"),event("a",2,30000,20,"2026-01-01"),event("b",3,10000,8,"2026-01-02")),tracks)
  assertEquals(100000,result.listenedMs);assertEquals(3,result.plays);assertEquals("Alpha",result.songs.first().name)
  assertEquals("Jazz",result.genres.first().name);assertEquals(2,result.distinctSongs);assertEquals(20,result.peakHour)
  assertEquals("2026-01-01",result.peakDay);assertEquals(90000,result.peakDayMs)
 }
 @Test fun rangesUseLocalCalendarYearBoundaries() {
  val now=ZonedDateTime.of(2026,12,12,12,0,0,0,ZoneId.of("Asia/Singapore"))
  val wrapped=ReplayRange(2026)
  assertEquals("REPLAY'26",wrapped.subtitle)
  assertEquals("2026-01-01T00:00+08:00[Asia/Singapore]",java.time.Instant.ofEpochMilli(wrapped.since(now)).atZone(now.zone).toString())
  assertEquals("2027-01-01T00:00+08:00[Asia/Singapore]",java.time.Instant.ofEpochMilli(wrapped.until(now)).atZone(now.zone).toString())
  assertEquals(Long.MIN_VALUE,ReplayRange.Lifetime.since(now));assertEquals(Long.MAX_VALUE,ReplayRange.Lifetime.until(now))
 }
 @Test fun onlyMeaningfulListeningProducesEvents() {
  // Spec §7: >=30s or >=50% of duration, whichever is shorter.
  val a=MeaningfulPlayAccumulator();a.begin("a",1000,240000)
  assertNull(a.add("a",20000,11000));val result=a.add("a",10000,160000)!!
  assertEquals(30000,result.first.listenedDurationMs);assertEquals(30000L,result.second)
  assertEquals(10000L,a.add("a",10000,260000)!!.second)
  // Short track: 50% (20s of 40s) is the threshold, not the full 30s.
  val b=MeaningfulPlayAccumulator();b.begin("b",1000,40000)
  assertNull(b.add("b",19999,2000,40000));val short=b.add("b",1,2001,40000)!!
  assertEquals(20000,short.first.listenedDurationMs)
 }
 @Test fun durationLabels() {
  assertEquals("0m",durationLabel(59_999))
  assertEquals("59m",durationLabel(3_599_999))
  assertEquals("1h 0m",durationLabel(3_600_000))
  assertEquals("3h 2m",durationLabel(3*60*60*1000L+2*60*1000))
 }
 @Test fun weekStartsMondayAndCalendarWindowsExcludeTheNextBoundary() {
  val zone=ZoneId.of("Asia/Singapore")
  val now=ZonedDateTime.of(2026,12,25,12,0,0,0,zone)
  val dates=listOf("2025-12-31","2026-01-01","2026-12-01","2026-12-21","2026-12-28","2027-01-01")
  val events=dates.map { day -> event("a",java.time.LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli(),30_000,0,day) }
  fun plays(range: ReplayRange) = ReplayAnalytics.calculate(events.filter {
   it.playedAtEpochMs in range.since(now) until range.until(now)
  },tracks).plays
  assertEquals(1,plays(ReplayRange.Weekly))
  assertEquals(3,plays(ReplayRange.Monthly))
  assertEquals(4,plays(ReplayRange(2026)))
  assertEquals(6,plays(ReplayRange.Lifetime))
 }
 @Test fun listenerClockCountsSparseDecoderReportsButNeverPausedTimeOrSeeks() {
  val clock=ListeningClock()
  assertEquals(0L,clock.sample(1_000,0,0))
  assertEquals(0L,clock.sample(1_100,0,0))
  assertEquals(250L,clock.sample(1_300,250,0))
  assertEquals(250L,clock.sample(1_500,500,0))
  assertEquals(0L,clock.sample(1_600,110_000,1))
  assertEquals(100L,clock.sample(1_700,110_100,1))
  clock.stop()
  assertEquals(0L,clock.sample(80_000,110_100,1))
  assertEquals(0L,clock.sample(80_100,110_100,1))
  assertEquals(100L,clock.sample(80_200,110_200,1))
 }
 @Test fun recorderFlushesOnlyQualifiedPlaysAndCheckpointsNeverDoubleCount() {
  val recorder=MeaningfulPlayAccumulator(checkpointMs=15_000)
  assertNull(recorder.add("skip",1_000,5_000,80_000))
  assertNull(recorder.flush())
  val first=recorder.add("real",30_000,8_000,90_000)!!
  assertEquals(30_000L,first.second)
  assertNull(recorder.add("real",14_999,38_000,90_000))
  val checkpoint=recorder.add("real",1,52_999,90_000)!!
  assertEquals(15_000L,checkpoint.second)
  assertNull(recorder.add("real",350,53_000,90_000))
  val pause=recorder.flush()!!
  assertEquals(350L,pause.second)
  assertEquals(45_350L,pause.first.listenedDurationMs)
  assertEquals(first.first.eventId,pause.first.eventId)
  assertNull(recorder.flush())
 }
 @Test fun uniqueCountsExcludeUnplayedAndSeparateAlbumsWithTheSameTitle() {
  val a=tracks[0].copy(durationMs=200_000,genre="",album="Home")
  val b=tracks[1].copy(durationMs=200_000,genre="",album="Home")
  val result=ReplayAnalytics.calculate(listOf(
   event("a",120,60_000,8,"2026-02-03"),event("b",50,35_000,7,"2026-02-02"),
   event("b",80,40_000,7,"2026-02-02"),event("a",1,900,2,"2026-02-01")
  ),listOf(a,b,b.copy(id="unplayed",artist="Never played")))
  assertEquals(3,result.plays);assertEquals(135_000L,result.listenedMs)
  assertEquals(2,result.distinctSongs);assertEquals(2,result.distinctAlbums);assertEquals(2,result.distinctArtists)
  assertEquals(50L,result.firstPlayedAt);assertEquals(7,result.peakHour);assertEquals("2026-02-02",result.peakDay)
  assertEquals(2,result.longestStreakDays);assertTrue(result.genres.isEmpty())
 }
 @Test fun missingLocalTrackRetainsGenreAndCountsButDoesNotInventAPlaybackUri() {
  val row=event("gone",7,42_000,22,"2026-04-01").copy(title="Gone",genre="Jazz")
  val result=ReplayAnalytics.calculate(listOf(row),emptyList())
  assertEquals("Jazz",result.genres.single().name)
  assertEquals(1,result.distinctSongs)
  assertEquals(0,result.distinctAlbums)
  assertTrue(result.songs.single().track!!.uri.isBlank())
 }
 @Test fun streamedTracksCountFromSnapshotWithoutLibraryTrack() {
  val streamed=PlaybackHistoryEntity("e1","ytm:abc",1,120000,21,"2026-01-03",title="Streamed Song",artist="Streamer",album="Cloud Album")
  val result=ReplayAnalytics.calculate(listOf(streamed,event("a",2,60000,20,"2026-01-03")),tracks)
  assertEquals(180000,result.listenedMs);assertEquals(2,result.plays)
  assertEquals("Streamed Song",result.songs.first().name);assertEquals("Streamer",result.songs.first().subtitle)
  assertEquals("Streamer",result.artists.first().name);assertEquals("Cloud Album",result.albums.first().name)
  assertEquals(2,result.distinctSongs)
 }
}
