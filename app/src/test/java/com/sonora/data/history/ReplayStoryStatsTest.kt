package com.sonora.data.history

import com.sonora.player.LibraryState
import com.sonora.player.replayStates
import com.sonora.ui.replay.Chapter
import com.sonora.ui.replay.chapters
import java.time.*
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ReplayStoryStatsTest {
    private val zone = ZoneId.of("Asia/Makassar")
    private fun play(utc: String, song: String, minutes: Int, genre: String = "Rock") = PlaybackHistoryEntity(
        utc, song, Instant.parse(utc).toEpochMilli(), minutes * 60_000L, 13, "1998-08-01",
        song, "Artist", "Album", "https://example.org/$song.jpg", genre)

    private suspend fun story(year: Int, vararg rows: PlaybackHistoryEntity) = replayStates(
        flowOf(ReplayRange(year)), flowOf(Unit), flowOf(LibraryState()), flowOf(emptyMap()),
        query = { start, end -> rows.filter { it.playedAtEpochMs in start until end } },
        now = { LocalDate.of(year+1, 1, 1).atStartOfDay(zone) }).first()

    @Test fun localDatesLatestTieAndMonthlyWinnerByPlayCount() = runTest {
        val state = story(2026,
            play("2026-11-08T16:01:00Z", "A", 1), play("2026-11-08T16:06:00Z", "A", 1),
            play("2026-11-09T11:05:00Z", "B", 3, "Jazz"),
            play("2025-12-31T16:00:00Z", "C", 5), play("2025-12-31T15:59:00Z", "D", 99),
            play("2026-12-31T16:00:00Z", "E", 99))
        val stats = requireNotNull(state.story)
        assertEquals(365, stats.days.size)
        assertEquals(28, stats.days.keys.count { it.monthValue == 2 })
        assertEquals(LocalDate.of(2026, 11, 9), stats.peakDate)
        assertEquals(5L, stats.peakMinutes)
        assertEquals("A", stats.mostly?.name)
        assertEquals(listOf(1, 11), stats.months.keys.toList())
        assertEquals(2, stats.months[11]?.plays)
        assertEquals("C", stats.months[1]?.name)
        assertEquals(24, stats.hours.size)
        assertEquals(7 * 60_000L, stats.hours[0])
        assertEquals(3 * 60_000L, stats.hours[19])
        assertEquals(0, stats.peakHour)
        assertEquals(4, state.summary.plays)
        assertEquals(state.summary.listenedMs, stats.days.values.sum())
        assertEquals(Chapter.entries.toList(), chapters(state.summary, stats))
    }

    @Test fun leapDayAndExplorationIgnoreBlankAndUnknownTags() = runTest {
        val state = story(2028, play("2028-02-28T16:00:00Z", "A", 4),
            play("2028-02-29T01:00:00Z", "A", 2).copy(artist = "ARTIST", album = "aLbUm"),
            play("2028-02-29T02:00:00Z", "B", 1).copy(artist = "Unknown artist", album = "Unknown album"),
            play("2028-02-29T03:00:00Z", "Unknown title", 1).copy(artist = " ", album = ""),
            play("2028-02-29T04:00:00Z", "", 1).copy(artist = " ", album = ""))
        val stats = requireNotNull(state.story)
        assertEquals(29, stats.days.keys.count { it.monthValue == 2 })
        assertEquals(LocalDate.of(2028, 2, 29), stats.peakDate)
        assertEquals(listOf(2,1,1), listOf(stats.songs, stats.artists, stats.albums))
        assertEquals(Chapter.entries.size - 1, chapters(state.summary, stats).size)
        assertFalse(Chapter.Genres in chapters(state.summary, stats))
        assertFalse(Chapter.Genres in chapters(ReplaySummary(), null))
        assertEquals(emptyMap<Int, ReplayRank>(), story(2026).story?.months)
    }

    @Test fun allHourBucketsAndDeviceClockFormat() {
        for (hour in 0..23) assertEquals(when {
            hour < 5 -> PeakPersona.Late
            hour < 11 -> PeakPersona.Morning
            hour < 16 -> PeakPersona.Midday
            hour < 20 -> PeakPersona.Golden
            else -> PeakPersona.Night
        }, persona(hour))
        assertEquals("7 PM", hourLabel(19, false, Locale.US))
        assertEquals("19:00", hourLabel(19, true, Locale.US))
        assertEquals("12 AM", hourLabel(0, false, Locale.US))
        assertEquals("00:00", hourLabel(0, true, Locale.US))
    }
}
