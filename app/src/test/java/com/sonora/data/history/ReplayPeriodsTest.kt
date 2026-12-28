package com.sonora.data.history

import com.sonora.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class ReplayPeriodsTest {
    private val zone: ZoneId = ZoneId.of("Asia/Makassar") // WITA +08
    private val now: ZonedDateTime = ZonedDateTime.of(LocalDate.of(2026, 12, 27), LocalTime.of(15, 4), zone)

    private fun epoch(date: LocalDate) = date.atStartOfDay(zone).toInstant().toEpochMilli()

    @Test fun calendarBoundsUseLocalZone() {
        assertEquals(epoch(LocalDate.of(2026, 12, 21)), ReplayRange.Weekly.since(now))
        assertEquals(epoch(LocalDate.of(2026, 12, 28)), ReplayRange.Weekly.until(now))
        assertEquals(epoch(LocalDate.of(2026, 12, 1)), ReplayRange.Monthly.since(now))
        assertEquals(epoch(LocalDate.of(2027, 1, 1)), ReplayRange.Monthly.until(now))
        assertEquals(epoch(LocalDate.of(2026, 1, 1)), ReplayRange.Yearly.since(now))
        assertEquals(epoch(LocalDate.of(2027, 1, 1)), ReplayRange.Yearly.until(now))
        assertEquals(epoch(LocalDate.of(2025, 1, 1)), ReplayRange(2025).since(now))
        assertEquals(Long.MIN_VALUE, ReplayRange.Lifetime.since(now))
        assertEquals(Long.MAX_VALUE, ReplayRange.Lifetime.until(now))
    }

    @Test fun newYearMidnightPlayStaysInLocalYear() {
        val play = ZonedDateTime.of(LocalDate.of(2026, 1, 1), LocalTime.of(0, 30), zone)
        val midYear = ZonedDateTime.of(LocalDate.of(2026, 6, 15), LocalTime.NOON, zone)
        assertTrue(ReplayRange.Yearly.since(midYear) <= play.toInstant().toEpochMilli())
        assertEquals(epoch(LocalDate.of(2026, 1, 1)), ReplayRange.Yearly.since(midYear))
    }

    @Test fun rangeLabelsAreHonest() {
        assertEquals("THIS WEEK \u00b7 Dec 21\u201327", ReplayRange.Weekly.rangeLabel(now, Locale.US))
        assertEquals("THIS MONTH \u00b7 Dec 2026", ReplayRange.Monthly.rangeLabel(now, Locale.US))
        assertEquals("THIS YEAR \u00b7 2026", ReplayRange.Yearly.rangeLabel(now, Locale.US))
        assertEquals("ALL TIME", ReplayRange.Lifetime.rangeLabel(now, Locale.US))
    }

    private fun event(id: String, title: String, daysAgo: Long, listenedMs: Long) = PlaybackHistoryEntity(
        eventId = id, trackId = "t$id", playedAtEpochMs = now.toInstant().toEpochMilli() - daysAgo * 86_400_000L,
        listenedDurationMs = listenedMs, hourOfDay = 12, dateKey = "2026-12-01",
        title = title, artist = "Artist $id", album = "Album $id", artworkUri = "https://img.example/$id",
    )

    private fun window(range: ReplayRange, events: List<PlaybackHistoryEntity>) =
        ReplayAnalytics.calculate(
            events.filter { it.playedAtEpochMs in range.since(now)..<minOf(range.until(now), now.toInstant().toEpochMilli() + 1) },
            emptyList(), now.year,
        )

    @Test fun windowsExpandWithSyntheticCrossTimeData() {
        val events = listOf(
            event("a", "Song A", 2, 120_000),
            event("b", "Song B", 15, 180_000),
            event("c", "Song C", 60, 120_000),
            event("d", "Song D", 400, 120_000),
        )
        val weekly = window(ReplayRange.Weekly, events)
        val monthly = window(ReplayRange.Monthly, events)
        val yearly = window(ReplayRange.Yearly, events)
        val lifetime = window(ReplayRange.Lifetime, events)
        assertEquals(1, weekly.plays); assertEquals(2, monthly.plays)
        assertEquals(3, yearly.plays); assertEquals(4, lifetime.plays)
        assertEquals("Song A", weekly.songs.firstOrNull()?.name)
        assertEquals("Song B", monthly.songs.firstOrNull()?.name)
        assertTrue(weekly.listenedMs < monthly.listenedMs)
        assertTrue(monthly.listenedMs < yearly.listenedMs)
        assertTrue(yearly.listenedMs < lifetime.listenedMs)
    }

    @Test fun recentOnlyDataMakesWindowsEqualHonestly() {
        val events = listOf(event("a", "Song A", 1, 120_000), event("b", "Song B", 3, 120_000))
        val totals = listOf(ReplayRange.Weekly, ReplayRange.Monthly, ReplayRange.Yearly, ReplayRange.Lifetime)
            .map { window(it, events).plays }
        assertEquals(listOf(2, 2, 2, 2), totals)
    }
}

class ReplayArtworkCandidatesTest {
    private fun track(id: String, art: String?, pictureLength: Int = 0) = Track(
        id = id, uri = "content://media/$id", title = "Song $id", artist = "Artist",
        album = "Album", durationMs = 200_000, mimeType = "audio/flac", artworkUri = art,
        folder = "Local", pictureOffset = if (pictureLength > 0) 10L else null, pictureLength = pictureLength,
    )

    private fun event(trackId: String, art: String?) = PlaybackHistoryEntity(
        eventId = "e$trackId", trackId = trackId, playedAtEpochMs = 1_700_000_000_000L,
        listenedDurationMs = 60_000, hourOfDay = 10, dateKey = "2026-12-01",
        title = "Song $trackId", artist = "Artist", album = "Album", artworkUri = art,
    )

    @Test fun snapshotArtworkFillsInvalidLocalUri() {
        val local = track("v1", "android.resource://com.sonora/123")
        val summary = ReplayAnalytics.calculate(
            listOf(event("v1", "https://img.example/snap")),
            listOf(local),
        )
        val candidates = summary.songs.firstOrNull()?.artworkCandidates.orEmpty()
        assertTrue(candidates.any { it.artworkUri == "https://img.example/snap" })
    }

    @Test fun embeddedPictureCandidateKept() {
        val local = track("v1", null, pictureLength = 100)
        val summary = ReplayAnalytics.calculate(listOf(event("v1", null)), listOf(local))
        val candidates = summary.songs.firstOrNull()?.artworkCandidates.orEmpty()
        assertTrue(candidates.any { it.pictureLength == 100 })
    }

    @Test fun noArtworkAnywhereLeavesNoCoveredCandidate() {
        val local = track("v1", null)
        val summary = ReplayAnalytics.calculate(listOf(event("v1", null)), listOf(local))
        val candidates = summary.songs.firstOrNull()?.artworkCandidates.orEmpty()
        // No usable artwork anywhere: the UI's direct-track fallback also
        // misses, so the vinyl placeholder is the correct last resort.
        assertTrue(candidates.none { it.artworkUri?.isNotBlank() == true && it.pictureLength == 0 || it.pictureLength > 0 })
    }
}
