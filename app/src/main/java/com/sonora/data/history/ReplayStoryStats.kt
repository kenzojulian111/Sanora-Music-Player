package com.sonora.data.history

import com.sonora.data.Track
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.LocalTime
import java.util.Locale

internal enum class PeakPersona { Morning, Midday, Golden, Night, Late }
internal fun persona(hour: Int) = when (hour) {
    in 5..10 -> PeakPersona.Morning
    in 11..15 -> PeakPersona.Midday
    in 16..19 -> PeakPersona.Golden
    in 20..23 -> PeakPersona.Night
    else -> PeakPersona.Late
}
internal fun hourLabel(hour: Int, full: Boolean, locale: Locale): String = LocalTime.of(hour, 0)
    .format(DateTimeFormatter.ofPattern(if (full) "HH:mm" else "h a", locale))

data class ReplayStoryStats(
    val days: Map<LocalDate, Long>, val hours: List<Long>, val peakDate: LocalDate?,
    val mostly: ReplayRank?, val months: Map<Int, ReplayRank>,
    val songs: Int, val artists: Int, val albums: Int,
) {
    val peakHour get() = hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 }
    val peakMinutes get() = (days[peakDate] ?: 0L) / 60_000
    val highlights get() = months.values + listOfNotNull(mostly)
}

/** Share the analytics eligibility gate. Bucket the original timestamp, never a stale stored date key. */
internal class StoryCalendar(private val year: Int, private val zone: ZoneId) {
    private val days = buildMap<LocalDate, Long> {
        for (month in 1..12) {
            val ym = YearMonth.of(year, month)
            for (day in 1..ym.lengthOfMonth()) put(ym.atDay(day), 0L)
        }
    }.toMutableMap()
    private val hours = LongArray(24)
    private val songs = mutableSetOf<String>()
    private val months = sortedMapOf<Int, MutableMap<String, Entry>>()
    private val daily = mutableMapOf<LocalDate, MutableMap<String, Entry>>()
    private class Entry(val track: Track) {
        var count = 0
        var ms = 0L
        val art = ReplayArtwork()
    }
    fun record(event: PlaybackHistoryEntity, track: Track?) {
        val time = Instant.ofEpochMilli(event.playedAtEpochMs).atZone(zone)
        if (time.year != year) return
        val day = time.toLocalDate()
        days[day] = days.getValue(day) + event.listenedDurationMs
        hours[time.hour] += event.listenedDurationMs
        if (track == null || track.id.isBlank() || track.title.tag().isEmpty() || track.title.trim().equals("Unknown title", true)) return
        songs.add(track.id)
        fun MutableMap<String, Entry>.add() {
            val song = getOrPut(track.id) { Entry(track) }
            song.count++
            song.ms += event.listenedDurationMs
            song.art.add(track, event)
        }
        months.getOrPut(day.monthValue) { mutableMapOf() }.add()
        daily.getOrPut(day) { mutableMapOf() }.add()
    }
    fun finish(summary: ReplaySummary, sources: ReplayCoverSources): ReplayStoryStats {
        fun best(rows: Map<String, Entry>): ReplayRank {
            val e = rows.values.minWith(compareByDescending<Entry> { it.count }.thenByDescending { it.ms }
                .thenBy { it.track.title }.thenBy { it.track.id })
            return ReplayRank(e.track.title, e.track.artist, e.ms, e.count, e.track, e.art.candidates(sources))
        }
        val day = days.keys.maxWithOrNull(compareBy<LocalDate> { days.getValue(it) }.thenBy { it })?.takeIf { days.getValue(it) > 0 }
        return ReplayStoryStats(days, hours.toList(), day, daily[day]?.let(::best), months.mapValues { best(it.value) },
            songs.size, summary.distinctArtists, summary.distinctAlbums)
    }
}
