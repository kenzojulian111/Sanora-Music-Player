package com.sonora.data

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Conservative metadata matching; unwanted versions cannot win on title similarity alone. */
object PlaylistTrackMatcher {
    private val marks = Regex("\\p{M}+")
    private val descriptors = Regex("(?i)\\b(?:official\\s+(?:music\\s+)?(?:audio|video)|lyrics?|audio\\s+only)\\b")
    private val punctuation = Regex("[^\\p{L}\\p{N}]+")
    private val spaces = Regex("\\s+")
    private val topic = Regex("(?i)\\s*-\\s*topic$")
    private val vevo = Regex("(?i)vevo$")

    fun normalize(value: String): String = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        .replace(marks, "").replace(descriptors, " ").replace(punctuation, " ").trim().replace(spaces, " ")

    private fun artist(value: String) = normalize(value.substringBefore(',').substringBefore(" feat.")
        .replace(topic, "").replace(vevo, ""))
    private val variants = listOf("cover", "remix", "live", "sped up", "slowed", "nightcore", "karaoke", "instrumental", "acoustic")
        .map { Regex("(?:^| )" + Regex.escape(it) + "(?: |$)") }

    private class Metadata(title: String, artistName: String, val durationMs: Long) {
        val name = normalize(title)
        val artist = artist(artistName)
        val versions = variants.foldIndexed(0) { index, mask, pattern ->
            if (pattern.containsMatchIn(name)) mask or (1 shl index) else mask
        }
    }

    fun score(title: String, artist: String, durationMs: Long, candidate: Track, officialAudio: Boolean = false): Double =
        score(Metadata(title, artist, durationMs), Metadata(candidate.title, candidate.artist, candidate.durationMs), officialAudio)

    private fun score(wanted: Metadata, found: Metadata, officialAudio: Boolean): Double {
        if (found.versions and wanted.versions.inv() != 0) return 0.0
        val delta = if (wanted.durationMs > 0 && found.durationMs > 0) abs(wanted.durationMs - found.durationMs) else null
        if (delta != null && delta > 5_000) return 0.0
        val titleScore = similarity(wanted.name, found.name)
        if (titleScore < .82) return 0.0
        val artistScore = similarity(wanted.artist, found.artist)
        if (artistScore < .78) return 0.0
        val durationScore = delta?.let { 1.0 - it / 10_000.0 } ?: .35
        return titleScore * .48 + artistScore * .32 + durationScore * .17 + if (officialAudio) .03 else 0.0
    }

    fun best(title: String, artist: String, durationMs: Long, candidates: List<Pair<Track, Boolean>>): Track? =
        Index(candidates).best(title, artist, durationMs)

    internal class Index(candidates: List<Pair<Track, Boolean>>) {
        private val entries = candidates.map { (track, official) ->
            Triple(track, official, Metadata(track.title, track.artist, track.durationMs))
        }

        fun best(title: String, artist: String, durationMs: Long): Track? {
            val wanted = Metadata(title, artist, durationMs)
            var winner: Track? = null
            var highest = .79
            for ((track, official, metadata) in entries) {
                val rating = score(wanted, metadata, official)
                if (rating > highest || (winner == null && rating == highest)) {
                    highest = rating
                    winner = track
                }
            }
            return winner
        }
    }

    private fun similarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0
        val cost = IntArray(b.length + 1) { it }
        a.forEachIndexed { i, c ->
            var diagonal = cost[0]; cost[0] = i + 1
            b.forEachIndexed { j, d ->
                val previous = cost[j + 1]
                cost[j + 1] = if (c == d) diagonal else 1 + minOf(diagonal, previous, cost[j])
                diagonal = previous
            }
        }
        return 1.0 - cost.last().toDouble() / maxOf(a.length, b.length)
    }
}
