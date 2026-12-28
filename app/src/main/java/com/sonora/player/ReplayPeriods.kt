package com.sonora.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.sonora.data.history.PlaybackHistoryEntity
import com.sonora.data.history.ReplayAnalytics
import com.sonora.data.history.ReplayLiveArtwork
import com.sonora.data.history.ReplayRange
import com.sonora.data.history.ReplayCoverSources
import com.sonora.data.history.StoryCalendar
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

internal fun Context.replayCalendarChanges(): Flow<Unit> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { trySend(Unit) }
    }
    val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
    }
    ContextCompat.registerReceiver(this@replayCalendarChanges, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    awaitClose { unregisterReceiver(receiver) }
}

private data class ReplayEvents(
    val range: ReplayRange, val date: LocalDate, val current: List<PlaybackHistoryEntity>,
    val zone: ZoneId, val previous: List<PlaybackHistoryEntity> = emptyList(),
)

/** Room emits an initial invalidation. Recompute both bounds together on every change,
 * including a new play after the screen opened or a local calendar rollover. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal fun replayStates(
    ranges: Flow<ReplayRange>, refresh: Flow<Unit>, library: Flow<LibraryState>,
    artwork: Flow<Map<String, List<String>>>,
    query: suspend (Long, Long) -> List<PlaybackHistoryEntity>,
    liveArtwork: Flow<ReplayLiveArtwork> = flowOf(ReplayLiveArtwork()),
    now: () -> ZonedDateTime = { ZonedDateTime.now(ZoneId.systemDefault()) },
): Flow<ReplayState> {
    val events = combine(ranges, refresh) { range, _ -> range }.mapLatest { range ->
        val time = now()
        val date = time.toLocalDate()
        val start = range.since(time)
        val priorStart = range.year?.let { ReplayRange(it - 1).since(time) }
        // SQL uses an exclusive upper bound. Include the current millisecond.
        val end = minOf(range.until(time), time.toInstant().toEpochMilli() + 1)
        val rows = query(priorStart ?: start, end)
        if (priorStart == null) ReplayEvents(range, date, rows, time.zone) else {
            val (current, prior) = rows.partition { it.playedAtEpochMs >= start }
            ReplayEvents(range, date, current, time.zone, prior)
        }
    }
    // A scan updates the indexed tracks and their download aliases together.
    val sources = library.map { it.tracks to it.downloads }.distinctUntilChanged()
    return combine(events, sources, artwork, liveArtwork) { period, (tracks, downloads), covers, live ->
        val year = period.range.year ?: period.date.year
        val previous = period.previous.takeIf { it.isNotEmpty() }?.let {
            ReplayAnalytics.calculate(it, tracks, year - 1, covers, downloads, live).takeIf { stats -> stats.plays > 0 }
        }
        val calendar = period.range.year?.let { StoryCalendar(it, period.zone) }
        val summary = ReplayAnalytics.aggregate(period.current, tracks, year, covers, downloads, live, calendar)
        val story = calendar?.finish(summary, ReplayCoverSources(tracks.associateBy { it.id }, downloads, covers, live))
        ReplayState(period.range, summary, previous, ready = true, asOf = period.date, story = story)
    }
}
