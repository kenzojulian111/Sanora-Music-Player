package com.sonora.data

import android.content.SharedPreferences
import kotlin.math.roundToLong

internal data class LyricsTiming(
    val delayMs: Int = 0,
    private val stretch: Int = 1000, // Preserve the previous per-mille setting until duration is edited.
    private val durationDeltaMs: Long = 0,
) {
    fun stepDelay(direction: Int) = copy(delayMs = (delayMs + direction * STEP_MS).coerceIn(-120_000, 120_000))

    fun durationChangeMs(spanMs: Long): Long =
        if (stretch == 1000) durationDeltaMs.coerceIn(-spanMs / 2, spanMs)
        else (spanMs * ((stretch - 1000) / 1000.0)).roundToLong()

    fun stepDuration(direction: Int, spanMs: Long): LyricsTiming {
        val next = durationChangeMs(spanMs) + direction * STEP_MS
        // Keep the original 50–200% limits without ever taking a fractional step.
        return if (next in (-spanMs / 2)..spanMs) copy(stretch = 1000, durationDeltaMs = next) else this
    }

    fun applyTo(lines: List<LyricLine>, originMs: Long = 0, spanMs: Long = lyricSpanMs(lines, originMs)): List<LyricLine> {
        if (delayMs == 0 && stretch == 1000 && durationDeltaMs == 0L && originMs == 0L) return lines
        val scale = if (spanMs > 0) 1.0 + durationChangeMs(spanMs).toDouble() / spanMs else 1.0
        fun adjust(ms: Long) = ((ms - originMs) * scale + delayMs).roundToLong().coerceAtLeast(0)
        return lines.map { line ->
            if (line.timeMs < 0) line else line.copy(
                timeMs = adjust(line.timeMs),
                marks = line.marks.map { it.copy(timeMs = adjust(it.timeMs)) },
                wordTimings = line.wordTimings.map { it.copy(startMs = adjust(it.startMs), endMs = adjust(it.endMs)) }
                    .filter { it.endMs > it.startMs },
            )
        }
    }

    fun save(prefs: SharedPreferences, key: String) {
        prefs.edit().putInt("delay:$key", delayMs).putInt("stretch:$key", stretch)
            .putLong("durationDeltaMs:$key", durationDeltaMs).apply()
    }

    companion object {
        const val STEP_MS = 100

        fun read(prefs: SharedPreferences, key: String) = LyricsTiming(
            prefs.getInt("delay:$key", 0), prefs.getInt("stretch:$key", 1000),
            prefs.getLong("durationDeltaMs:$key", 0L),
        )
    }
}

// The last word can end after the last line starts. Use the original timestamps, never the adjusted copy.
internal fun lyricSpanMs(lines: List<LyricLine>, originMs: Long): Long =
    (lines.maxOfOrNull { it.marks.lastOrNull()?.timeMs ?: it.timeMs } ?: 0L)
        .minus(originMs).coerceAtLeast(0L)

internal fun Track.lyricOrigin(source: LyricsSource) =
    if (source == LyricsSource.Local && sampleRate > 0) startFrame * 1000 / sampleRate else 0L
