package com.sonora.data

import com.google.gson.Gson
import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlin.math.abs

/** Inject authenticated providers only. Qobuz prefilters exact ISRC results. */
class WaterfallTrackResolver(
    private val qobuz: (suspend (String, Boolean) -> List<Track>)? = null,
    private val addon: (suspend (String) -> List<YtmCandidate>)? = null,
    private val ytm: (suspend (String) -> List<YtmCandidate>)? = null,
    private val now: () -> Long = System::currentTimeMillis
) {
    data class YtmCandidate(val track: Track, val videoType: String)

    suspend fun resolve(row: ImportedPlaylistTrackEntity, local: List<Track>): ImportedPlaylistTrackEntity {
        val time = now()
        val ttl = when (row.resolvedOrigin) {
            "LOCAL_FLAC" -> 7 * DAY
            "QOBUZ_FLAC", "YTM_OPUS", "YTM_OMV", "ADDON" -> DAY
            else -> 0L
        }
        fun matches(t: Track) = (t.mimeType?.contains("flac", true) == true || t.uri.endsWith(".flac", true)) &&
            abs(t.durationMs - row.durationMs) <= 3000 && fold(t.title) + "|" + fold(t.artist.substringBefore(',')) == row.normalizedKey
        if (!row.resolvedTargetId.isNullOrBlank() && row.resolvedAtEpochMs?.let { time - it in 0L until ttl } == true &&
            (row.resolvedOrigin != "LOCAL_FLAC" || local.any { it.id == row.resolvedTargetId && matches(it) })) return row

        val trace = mutableListOf<Map<String, String>>()
        fun record(step: String, outcome: String) {
            trace.add(mapOf("step" to step, "outcome" to outcome))
        }
        fun result(origin: String?, track: Track?) = row.copy(resolvedOrigin = origin,
            resolvedTargetId = track?.id, resolvedAtEpochMs = time, resolutionTrace = gson.toJson(trace))
        suspend fun search(step: String, enabled: Boolean, find: suspend () -> Track?): Track? {
            if (!enabled) {
                record(step, "UNAUTH")
                return null
            }
            return try {
                find().also { record(step, if (it == null) "MISS" else "MATCH") }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                record(step, "UNAUTH")
                null
            } catch (_: Exception) {
                record(step, "ERROR")
                null
            }
        }
        search("local", true) { local.firstOrNull(::matches) }?.let { return result("LOCAL_FLAC", it) }
        val query = row.title + " " + row.artist.substringBefore(',').trim()
        row.isrc?.takeIf { it.isNotBlank() }?.let { code ->
            search("qobuz_isrc", qobuz != null) { qobuz?.invoke(code, true)?.firstOrNull() }
                ?.let { return result("QOBUZ_FLAC", it) }
        }
        search("qobuz_title", qobuz != null) {
            best(row, qobuz?.invoke(query, false).orEmpty(), false)
        }?.let { return result("QOBUZ_FLAC", it) }
        search("addon", addon != null) {
            val candidates = addon?.invoke(query).orEmpty()
            best(row, candidates.map { it.track }, true)
        }?.let { return result("ADDON", it) }
        search("ytm", ytm != null) {
            // Both catalogue songs (ATV) and music videos (OMV) are playable
            // sources; the strict unknown-duration rule in best() still guards
            // against a video whose length does not match the row.
            val songs = ytm?.invoke(query).orEmpty().filter {
                it.videoType == "ATV" || it.videoType == "MUSIC_VIDEO_TYPE_ATV" ||
                    it.videoType == "OMV" || it.videoType == "MUSIC_VIDEO_TYPE_OMV"
            }
            best(row, songs.map { it.track }, true)
        }?.let { return result(if (it.isYtmMusicVideo()) "YTM_OMV" else "YTM_OPUS", it) }
        record("resolution", "NO_SOURCE")
        return result(null, null)
    }

    private fun best(row: ImportedPlaylistTrackEntity, tracks: List<Track>, youtube: Boolean): Track? {
        val title = fold(row.title)
        val artist = fold(row.artist.substringBefore(','))
        return tracks.mapNotNull { track ->
            val unknown = youtube && track.durationMs <= 0
            // YouTube durations routinely differ by a few seconds (intros,
            // fades); only reject beyond that when the duration is known.
            val tolerance = if (youtube) 5000L else 3000L
            if (!unknown && abs(track.durationMs - row.durationMs) > tolerance) return@mapNotNull null
            val t = similarity(title, fold(track.title))
            val a = similarity(artist, fold(track.artist.substringBefore(',')))
            val eligible = when {
                unknown -> t >= .90 && a >= .90
                youtube -> t >= .80 && a >= .75
                else -> t >= .85 && a >= .80
            }
            if (eligible) track to (t + a) else null
        }.maxByOrNull { it.second }?.first
    }

    private fun fold(value: String) = Normalizer.normalize(value.trim().lowercase(), Normalizer.Form.NFD)
        .replace(marks, "")

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val costs = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            var diagonal = costs[0]
            costs[0] = i + 1
            for (j in b.indices) {
                val above = costs[j + 1]
                costs[j + 1] = if (a[i] == b[j]) diagonal else 1 + minOf(diagonal, above, costs[j])
                diagonal = above
            }
        }
        return 1.0 - costs.last().toDouble() / maxOf(a.length, b.length)
    }

    private companion object {
        const val DAY = 86_400_000L
        val gson = Gson()
        val marks = Regex("""\p{M}+""")
    }
}
