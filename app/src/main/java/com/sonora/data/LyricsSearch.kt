package com.sonora.data

import kotlin.math.abs

private val creditSeparator = Regex("""\s+[-–—|/]\s+""")
private val annotation = Regex("""[\[(【（]([^()\[\]【】（）]+)[\]）)】]""")
private val decoration = Regex(
    """(?i)(?:(?:feat\.?|ft\.?)\s+.+|(?:official\s+)?(?:music video|lyric[s]? video|audio|mv|video|lyrics)|remaster(?:ed)?|tv\s*size|full\s*ver\.?|acoustic|single)"""
)
private val coverMarker = Regex("""(?i)(?:\bcover(?:ed)?\b|歌ってみた|\barranged\s+by\b|\bacoustic\b|\bver\.?\b)""")
private val coverCredit = Regex("""(?i)\s+(?:[-–—|/]\s+)?(?:cover(?:ed)?\s+by|feat\.?|ft\.?)\s+.+$""")
private val originalArtistInParen = Regex("""(?i)^(.+?)\s+cover$""")
private val trackNumber = Regex("""^\d{1,3}[.)]\s+""")
private val trailingInfo = Regex("""(?i)(?:cover|acoustic cover|remaster(?:ed)?|tv\s*size|full\s*ver\.?|single|live|acoustic|official (?:music video|audio|mv|video|lyrics))""")
private val trailingSingle = Regex("""(?i)\s*[-–—]\s*single\s*$""")
private val whitespaceCollapse = Regex("""\s+""")
private val punctNoise = Regex("""[\p{Punct}　・、。「」『』【】（）]+""")

internal fun normalizeLyricsKey(value: String): String =
    value.lowercase().replace(punctNoise, " ").replace(whitespaceCollapse, " ").trim()

internal fun detectCover(title: String): Boolean = coverMarker.containsMatchIn(title)

internal fun extractOriginalArtist(title: String, trackArtist: String = ""): String? {
    annotation.findAll(title).forEach { match ->
        val label = match.groupValues[1].trim()
        originalArtistInParen.matchEntire(label)?.let { inner ->
            val candidate = inner.groupValues[1].trim()
            if (candidate.isNotEmpty() && !candidate.equals(trackArtist.trim(), ignoreCase = true) &&
                !candidate.equals("acoustic", ignoreCase = true) && !candidate.equals("live", ignoreCase = true)
            ) return candidate
        }
    }
    val parts = title.split(creditSeparator)
    if (parts.size == 2 && detectCover(title)) {
        val right = annotation.replace(parts[1], " ").trim()
        if (right.isNotEmpty() && !right.equals(trackArtist.trim(), ignoreCase = true)) {
            return right
        }
    }
    return null
}

// Only remove credits at clear boundaries. A name may also be part of the real song title.
internal fun lyricsTitle(title: String, artist: String = "", albumArtist: String = "", album: String = ""): String {
    val original = title.trim().replace(trailingSingle, "").trim()
    fun isArtist(value: String) = value.equals(artist.trim(), true) || value.equals(albumArtist.trim(), true)
    fun isAlbum(value: String) = value.equals(album.trim(), true)
    var isCover = detectCover(original)
    val stripped = annotation.replace(original) { match ->
        val label = match.groupValues[1].trim()
        when {
            coverMarker.containsMatchIn(label) -> { isCover = true; " " }
            isArtist(label) || isAlbum(label) || decoration.matches(label) -> " "
            else -> match.value
        }
    }.trim().replace(coverCredit) { match ->
        if (coverMarker.containsMatchIn(match.value)) isCover = true
        ""
    }.trim().replace(trackNumber, "").replace(trailingSingle, "").trim()
    val parts = stripped.split(creditSeparator)
    if (parts.size == 1) return stripped.ifBlank { original }
    val remaining = parts.filterIndexed { i, part ->
        !isArtist(part) && !(i > 0 && trailingInfo.matches(part)) &&
            !(i == 0 && part.length <= 2 && part.all(Char::isDigit) && parts.size > 2)
    }
    if (remaining.isEmpty()) return stripped.ifBlank { original }
    if (isCover && remaining.size == 2 && parts.none(::isArtist) && !isAlbum(remaining.first())) return remaining.last().trim()
    val titles = remaining.filterNot(::isAlbum).ifEmpty { remaining }
    return if (titles.size == parts.size) stripped else titles.joinToString(" - ")
}

internal fun Track.lyricsSearchTitle() = lyricsTitle(title, artist, albumArtist, album)

internal data class LyricsLookup(
    val title: String,
    val durationMs: Long,
    val artist: String = "",
    val album: String = "",
    val isCover: Boolean = false,
    val extractedOriginalArtist: String? = null,
) {
    companion object {
        fun fromTrack(track: Track): LyricsLookup = LyricsLookup(
            title = track.lyricsSearchTitle(),
            durationMs = track.durationMs,
            artist = track.artist.trim(),
            album = track.album.trim(),
            isCover = detectCover(track.title),
            extractedOriginalArtist = extractOriginalArtist(track.title, track.artist),
        )
    }
}

internal data class LyricsCandidateEvaluation(
    val accepted: Boolean,
    val score: Int,
    val lowConfidence: Boolean,
    val durationDiffMs: Long?,
    val artistMatched: Boolean,
)

internal fun artistsMatch(candidateArtist: String, lookup: LyricsLookup): Boolean {
    val c = normalizeLyricsKey(candidateArtist)
    if (c.isEmpty()) return false
    val targets = listOfNotNull(lookup.artist, lookup.extractedOriginalArtist)
        .map(::normalizeLyricsKey)
        .filter { it.isNotEmpty() }
    return targets.any { t -> c == t || c.contains(t) || t.contains(c) }
}

/**
 * Evaluates a provider candidate using the tiered duration + artist rules:
 * - Artist matched: accept when duration diff <= 8s (high confidence).
 * - Cover without artist match: accept best-effort within ±8s (lowConfidence = true).
 * - Non-cover without artist match: strict ±4s duration gate; otherwise reject.
 */
internal fun evaluateLyricsCandidate(
    candidateTitle: String,
    candidateArtist: String,
    candidateDurationMs: Long?,
    lookup: LyricsLookup,
    synced: Boolean = false,
): LyricsCandidateEvaluation {
    val titleNorm = normalizeLyricsKey(candidateTitle)
    val queryNorm = normalizeLyricsKey(lookup.title)
    if (titleNorm.isEmpty() || queryNorm.isEmpty()) {
        return LyricsCandidateEvaluation(false, -1, false, null, false)
    }
    val titleMatched = titleNorm == queryNorm
    if (!titleMatched) {
        return LyricsCandidateEvaluation(false, -1, false, null, false)
    }
    val artistMatched = artistsMatch(candidateArtist, lookup)
    val diffMs = if (candidateDurationMs != null && candidateDurationMs > 0L && lookup.durationMs > 0L) {
        abs(candidateDurationMs - lookup.durationMs)
    } else null

    val hasArtistExpectation = lookup.artist.isNotBlank() || !lookup.extractedOriginalArtist.isNullOrBlank()
    val accepted: Boolean
    val lowConfidence: Boolean
    when {
        artistMatched -> {
            accepted = diffMs == null || diffMs <= 8_000L
            lowConfidence = false
        }
        !hasArtistExpectation -> {
            accepted = diffMs == null || diffMs <= 8_000L
            lowConfidence = false
        }
        lookup.isCover -> {
            accepted = diffMs != null && diffMs <= 8_000L
            lowConfidence = true
        }
        else -> {
            // Non-cover with mismatched artist: strict ±4s gate only.
            accepted = diffMs != null && diffMs <= 4_000L
            lowConfidence = true
        }
    }
    if (!accepted) {
        return LyricsCandidateEvaluation(false, -1, lowConfidence, diffMs, artistMatched)
    }
    var score = 100
    if (artistMatched) score += 200
    if (synced) score += 25
    if (diffMs != null) score -= (diffMs / 250L).toInt().coerceAtMost(60)
    return LyricsCandidateEvaluation(true, score, lowConfidence, diffMs, artistMatched)
}

/**
 * Sanity check for synced LRC cue timestamps:
 * - Reject when song duration >= 120s and lastCueMs < durationMs - 25s (without strong artist match).
 * - Reject when lastCueMs > durationMs + 15s.
 */
internal fun isLyricsCueSanityValid(
    lastCueMs: Long,
    durationMs: Long,
    strongArtistMatch: Boolean,
): Boolean {
    if (durationMs <= 0L || lastCueMs <= 0L) return true
    if (lastCueMs > durationMs + 15_000L) return false
    if (durationMs >= 120_000L && !strongArtistMatch && lastCueMs < durationMs - 25_000L) return false
    return true
}

/**
 * Non-destructive sync offset convention:
 * - +500ms (+0.5s) = lyrics SLOWER / delayed: effectivePosMs = (positionMs - offsetMs).coerceAtLeast(0L)
 * - -500ms (-0.5s) = lyrics FASTER: effectivePosMs = (positionMs - offsetMs).coerceAtLeast(0L)
 */
internal fun effectiveLyricsPositionMs(positionMs: Long, offsetMs: Long): Long =
    (positionMs - offsetMs).coerceAtLeast(0L)

internal const val LYRICS_MATCHER_VERSION = 2
