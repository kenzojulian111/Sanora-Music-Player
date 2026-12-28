package com.sonora.player

import com.sonora.data.history.PlaybackHistoryEntity
import com.sonora.data.history.ReplayRange
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class ReplayPeriodsTest {
    private val wita = ZoneId.of("Asia/Makassar")
    private var now = ZonedDateTime.of(2026, 12, 27, 12, 0, 0, 0, wita)
    private val events = mutableListOf<PlaybackHistoryEntity>()
    private val range = MutableStateFlow(ReplayRange.Weekly)
    private val revision = MutableStateFlow(0)
    private val windows = mutableListOf<Pair<Long, Long>>()
    private val states = replayStates(range, revision.map { Unit }, flowOf(LibraryState()), flowOf(emptyMap()),
        query = { since, end ->
            windows += since to end
            events.filter { it.playedAtEpochMs in since until end }
        }, now = { now })

    private fun play(song: String, at: ZonedDateTime, count: Int = 1) {
        repeat(count) {
            events += PlaybackHistoryEntity(events.size.toString(), song, at.toInstant().toEpochMilli(),
                60_000, at.hour, at.toLocalDate().toString(), title = song)
        }
    }

    private fun ReplayState.assertTab(tab: ReplayRange, plays: Int, vararg ranking: String) {
        assertTrue(ready)
        assertEquals(tab, range)
        assertNull(range.year)
        assertNull(previous)
        assertEquals(plays, summary.plays)
        assertEquals(60_000L * plays, summary.listenedMs)
        assertEquals(ranking.toList(), summary.songs.map { it.name })
    }

    @Test fun switchingTabsChangesTotalsAndTopSongsOnTheSameSubscription() = runTest {
        play("A", now.minusDays(2))
        play("B", now.minusDays(15), 2)
        play("C", now.minusMonths(2), 3)
        play("D", now.minusYears(1), 4)
        play("Future", now.plusNanos(1_000_000), 5)
        val seen = mutableListOf<ReplayState>()
        states.onEach { seen.add(it) }.launchIn(backgroundScope)
        fun checkTab(tab: ReplayRange, plays: Int, vararg ranking: String) {
            range.value = tab
            runCurrent()
            seen.last().assertTab(tab, plays, *ranking)
        }
        checkTab(ReplayRange.Weekly, 1, "A")
        checkTab(ReplayRange.Monthly, 3, "B", "A")
        checkTab(ReplayRange.Yearly, 6, "C", "B", "A")
        checkTab(ReplayRange.Lifetime, 10, "D", "C", "B", "A")
        checkTab(ReplayRange.Weekly, 1, "A")
    }

    @Test fun identicalTotalsStillQueryDifferentCalendarWindowsThroughNow() = runTest {
        play("A", now.minusDays(2))
        play("B", now, 2)
        val seen = mutableListOf<ReplayState>()
        states.onEach { seen.add(it) }.launchIn(backgroundScope)
        val end = now.toInstant().toEpochMilli() + 1
        // Local midnights in Makassar (UTC+8), independent of ReplayRange.since().
        val starts = listOf(
            ReplayRange.Weekly to Instant.parse("2026-12-20T16:00:00Z").toEpochMilli(),
            ReplayRange.Monthly to Instant.parse("2026-11-30T16:00:00Z").toEpochMilli(),
            ReplayRange.Yearly to Instant.parse("2025-12-31T16:00:00Z").toEpochMilli(),
            ReplayRange.Lifetime to Long.MIN_VALUE,
        )
        for ((tab, start) in starts) {
            range.value = tab
            runCurrent()
            assertEquals(start to end, windows.last())
            seen.last().assertTab(tab, 3, "B", "A")
        }
    }

    @Test fun weekCrossingMonthIncludesMondayButExcludesSundayEvenWhenBothAreRecent() = runTest {
        now = ZonedDateTime.of(2026, 12, 1, 12, 0, 0, 0, wita) // Tuesday
        val monday = now.minusDays(1).withHour(0)
        play("Sunday", monday.minusNanos(1_000_000), 2)
        play("Monday", monday)
        val seen = mutableListOf<ReplayState>()
        states.onEach { seen.add(it) }.launchIn(backgroundScope)
        fun checkTab(tab: ReplayRange, plays: Int, vararg songs: String) {
            range.value = tab
            runCurrent()
            seen.last().assertTab(tab, plays, *songs)
        }
        checkTab(ReplayRange.Weekly, 1, "Monday")
        assertEquals("THIS WEEK · Nov 30–Dec 1", seen.last().range.rangeLabel(seen.last().asOf, Locale.US))
        checkTab(ReplayRange.Monthly, 0)
        checkTab(ReplayRange.Yearly, 3, "Sunday", "Monday")
        checkTab(ReplayRange.Lifetime, 3, "Sunday", "Monday")
    }

    @Test fun emptyWeeksUpdateTheDisplayedDateEvenWhenTheTotalsStayEqual() = runTest {
        val state = states.stateIn(backgroundScope, SharingStarted.Eagerly, ReplayState())
        fun label() = state.value.run {
            assertTab(ReplayRange.Weekly, 0)
            range.rangeLabel(asOf, Locale.US)
        }
        runCurrent()
        assertEquals("THIS WEEK · Dec 21–27", label())
        now = now.plusDays(1).withHour(0)
        revision.value++
        runCurrent()
        assertEquals("THIS WEEK · Dec 28", label())
    }

    @Test fun mondayMonthAndYearStartExactlyAtLocalMidnight() = runTest {
        val midnight = Instant.parse("2023-12-31T16:00:00Z").atZone(wita) // Monday, Jan 1
        now = midnight
        play("Before", midnight.minusNanos(1_000_000))
        play("At midnight", midnight)
        for (period in listOf(ReplayRange.Weekly, ReplayRange.Monthly, ReplayRange.Yearly)) {
            range.value = period
            assertEquals("At midnight", states.first().summary.songs.single().name)
        }
        now = midnight.withZoneSameInstant(ZoneId.of("America/Los_Angeles"))
        assertEquals(2, states.first().summary.plays)
    }

    @Test fun rolloverClearsPreviousWeekAndLiveRoomChangesAdvanceTheCutoff() = runTest {
        play("Sunday", now)
        val seen = mutableListOf<ReplayState>()
        states.onEach { seen.add(it) }.launchIn(backgroundScope)
        runCurrent()
        assertEquals(1, seen.last().summary.plays)
        now = now.plusDays(1).withHour(0)
        revision.value++
        runCurrent()
        assertTrue(seen.last().ready)
        assertEquals(0, seen.last().summary.plays)
        assertTrue(seen.last().summary.songs.isEmpty())
        now = now.plusMinutes(5)
        play("Monday", now)
        revision.value++
        runCurrent()
        assertEquals("Monday", seen.last().summary.songs.single().name)
    }

    @Test fun anExplicitStoryYearStillComparesOnlyTwoCompletedLocalYears() = runTest {
        play("This year", now)
        play("Story", now.minusYears(1))
        play("Prior", now.minusYears(2))
        play("Older", now.minusYears(3))
        range.value = ReplayRange(2025)
        val story = states.first()
        assertEquals("Story", story.summary.songs.single().name)
        assertEquals("Prior", story.previous?.songs?.single()?.name)
    }
}
