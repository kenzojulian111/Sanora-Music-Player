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
  assertEquals(0L,ReplayRange.Lifetime.since(now));assertEquals(Long.MAX_VALUE,ReplayRange.Lifetime.until(now))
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
 @Test fun durationLabels() {assertEquals("3h 2m",durationLabel(3*60*60*1000L+2*60*1000));assertEquals("15m",durationLabel(15*60*1000L))}
 @Test fun streamedTracksCountFromSnapshotWithoutLibraryTrack() {
  val streamed=PlaybackHistoryEntity("e1","ytm:abc",1,120000,21,"2026-01-03",title="Streamed Song",artist="Streamer",album="Cloud Album")
  val result=ReplayAnalytics.calculate(listOf(streamed,event("a",2,60000,20,"2026-01-03")),tracks)
  assertEquals(180000,result.listenedMs);assertEquals(2,result.plays)
  assertEquals("Streamed Song",result.songs.first().name);assertEquals("Streamer",result.songs.first().subtitle)
  assertEquals("Streamer",result.artists.first().name);assertEquals("Cloud Album",result.albums.first().name)
  assertEquals(2,result.distinctSongs)
 }
}
