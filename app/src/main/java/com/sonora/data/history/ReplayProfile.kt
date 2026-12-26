package com.sonora.data.history

import com.sonora.data.Track
import java.time.Year
import java.util.Locale
import kotlin.math.roundToInt

fun formatReplayPillLabel(year: Int): String = "REPLAY'${(year % 100).toString().padStart(2, '0')}"

/**
 * The pill shows the current year once it has listening data; right after a
 * year rollover (no data yet for the new year) it stays on the latest year
 * that does have data, and falls back to the current year on an empty DB.
 */
fun resolveHomeReplayYear(currentYear: Int, availableYears: List<Int>): Int =
    if (currentYear in availableYears) currentYear else availableYears.maxOrNull() ?: currentYear

data class ReplayYear(val year: Int) {
    val short = (year % 100).toString().padStart(2, '0')
    val pill = formatReplayPillLabel(year)
    val signature = "SONORA · REPLAY '$short"
    companion object {
        fun latest(years: List<Int>, now: Int = Year.now().value) = ReplayYear(resolveHomeReplayYear(now, years))
    }
}

internal fun String.tag() = trim().takeUnless { it.equals("null", true) || it.equals("unknown", true) } .orEmpty()
val ReplaySummary.unlocked get() = plays >= 3 && listenedMs >= 60_000L

enum class Sound(val label: String) {
    Night("Night Owl"), Repeat("On Repeat"), Open("Open Relationship"), Explore("Explorer"), Blend("Free Mix")
}

data class ReplayProfile(val sound: Sound = Sound.Blend, val caption: String = "",
                         val median: Int? = null, val format: String? = null)

internal class ProfileCounter(private val year: Int) {
    private val ids = hashSetOf<String>()
    private val durations = sortedMapOf<Int, Long>()
    private val formats = sortedMapOf<String, Int>()
    private var night = 0
    private var saved = 0
    private var tagged = 0

    fun add(event: PlaybackHistoryEntity, track: Track?) {
        ids.add(event.trackId)
        if (event.hourOfDay in 22..23 || event.hourOfDay in 0..3) night++
        if (track == null) return
        saved++
        track.mimeType?.substringAfter('/')?.tag()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let {
            formats[it] = (formats[it] ?: 0) + 1
        }
        val date = track.year?.trim() ?: return
        val release = (date.toIntOrNull() ?: runCatching { java.time.LocalDate.parse(date).year }.getOrNull()) ?: return
        if (release !in 1000..year) return
        tagged++
        durations[release] = (durations[release] ?: 0L) + event.listenedDurationMs
    }

    fun finish(plays: Int): ReplayProfile {
        if (plays == 0) return ReplayProfile()
        val repeats = plays - ids.size
        fun pct(n: Int) = (100.0 * n / plays).roundToInt().toString() + "%"
        val sound = when {
            night >= plays * .5 -> Sound.Night
            repeats >= plays * .5 -> if (saved >= plays * .5) Sound.Repeat else Sound.Open
            ids.size >= plays * .75 -> Sound.Explore
            else -> Sound.Blend
        }
        val caption = when (sound) {
            Sound.Night -> "${pct(night)} of plays started from 10 PM to 4 AM."
            Sound.Explore -> "${pct(ids.size)} of plays were first spins this year."
            else -> "${pct(repeats)} repeats · ${pct(saved)} of plays are in your library today."
        }
        var remaining = (durations.values.sum() + 1) / 2
        val median = if (tagged < plays * .3) null else durations.entries.firstOrNull {
            remaining -= it.value
            remaining <= 0
        }?.key
        return ReplayProfile(sound, caption, median, formats.maxByOrNull { it.value }?.key)
    }
}

data class Spotlight(val label: String, val number: Int?, val detail: String, val delta: Int?)
fun ReplaySummary.spotlight(year: Int, prior: ReplaySummary?): Spotlight {
    val previous = prior?.takeIf { it.plays > 0 }
    profile.median?.let { release ->
        val age = year - release
        return Spotlight("Listening Age", age, "Median release year · $release",
            previous?.profile?.median?.let { age - (year - 1 - it) })
    }
    val hour = peakHour
    return Spotlight("Peak Listening Hour", hour, hour?.let { "%02d:00 · Most minutes".format(Locale.US, it) } ?: "No hour recorded",
        previous?.peakHour?.let { if (hour == null) null else (hour - it + 36) % 24 - 12 })
}
