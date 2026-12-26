package com.sonora.data

import kotlin.math.abs

private val creditSeparator = Regex("""\s+[-–—|/／]\s+""")
private val slashCredit = Regex("""\s+[/／]\s+""")
private val annotation = Regex("""[\[(【（]([^()\[\]【】（）]+)[\]）)】]""")
private val decoration = Regex(
    """(?i)(?:(?:feat\.?|ft\.?)\s+.+|(?:official\s+)?(?:music video|lyric[s]? video|audio|mv|video|lyrics)|remaster(?:ed)?|tv\s*size|full\s*ver\.?|acoustic|single)"""
)
private val coverMarker = Regex("""(?i)(?:\bcover(?:ed)?\b|歌ってみた|\barranged\s+by\b|\bacoustic\b|\bver\.?\b)""")
private val coverCredit = Regex("""(?i)\s+(?:[-–—|/]\s+)?(?:cover(?:ed)?\s+by|feat\.?|ft\.?)\s+.+$""")
private val originalArtistInParen = Regex("""(?i)^(.+?)\s+cover$""")
private val trailingCover = Regex("""(?i)\s+(?:歌ってみた|(?:acoustic\s+)?ver\.?|acoustic)\s*$""")
private val trackNumber = Regex("""^\d{1,3}[.)]\s+""")
private val trailingInfo = Regex("""(?i)(?:cover|acoustic cover|remaster(?:ed)?|tv\s*size|full\s*ver\.?|single|live|acoustic|official (?:music video|audio|mv|video|lyrics))""")
private val trailingSingle = Regex("""(?i)\s*[-–—]\s*single\s*$""")
private val whitespaceCollapse = Regex("""\s+""")
private val punctNoise = Regex("""[\p{Punct}　・、。「」『』【】（）]+""")

internal fun normalizeLyricsKey(value: String): String =
    java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
        .lowercase().replace(punctNoise, " ").replace(whitespaceCollapse, " ").trim()

internal fun detectCover(title: String): Boolean = coverMarker.containsMatchIn(title) || slashCredit.containsMatchIn(title)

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
    val clean = annotation.replace(title, " ").trim().replace(coverCredit, "").replace(trailingCover, "")
    val parts = clean.split(creditSeparator)
    if (parts.size != 2 || !detectCover(title)) return null
    // "Title / Original" and "Original - Title (Cover by Singer)" use opposite orders.
    val original = if (slashCredit.containsMatchIn(clean)) parts.last() else parts.first()
    return original.trim().takeUnless { it.isBlank() || it.equals(trackArtist.trim(), true) || trailingInfo.matches(it) }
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
    }.trim().replace(trackNumber, "").replace(trailingSingle, "").replace(trailingCover, "").trim()
    val parts = stripped.split(creditSeparator)
    if (parts.size == 1) return stripped.ifBlank { original }
    val remaining = parts.filterIndexed { i, part ->
        !isArtist(part) && !(i > 0 && trailingInfo.matches(part)) &&
            !(i == 0 && part.length <= 2 && part.all(Char::isDigit) && parts.size > 2)
    }
    if (remaining.isEmpty()) return stripped.ifBlank { original }
    if (isCover && remaining.size == 2 && parts.none(::isArtist)) {
        if (slashCredit.containsMatchIn(stripped)) return remaining.first().trim()
        if (!isAlbum(remaining.first())) return remaining.last().trim()
    }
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

private val guestCredit = Regex("""(?i)\s+(?:feat\.?|ft\.?|featuring)\s+""")

private fun artistKey(value: String): String = normalizeLyricsKey(value.split(guestCredit, limit = 2).first())

internal fun artistsMatch(candidateArtist: String, lookup: LyricsLookup): Boolean {
    val candidate = artistKey(candidateArtist)
    if (candidate.isEmpty()) return false
    if (candidate == artistKey(lookup.artist)) return true
    // Multi-credit lookup artists ("Aiobahn +81, DEMONDICE") match on any segment.
    return lookup.artist.split(",").any { artistKey(it) == candidate }
}

/** Only a detected cover can fall back to a bare title, always with a duration gate. */
internal data class LyricsQuery(val title: String, val artist: String, val album: String) {
    val terms get() = listOf(title, artist, album).filter(String::isNotBlank).joinToString(" ")
}

internal fun LyricsLookup.queries(includeAlbum: Boolean): List<LyricsQuery> = buildList {
    // Duration is a scoring signal, not a prerequisite: streamed tracks often
    // have no known duration yet still match by title+artist.
    if (title.isBlank()) return@buildList
    if (artist.isNotBlank()) {
        if (includeAlbum && album.isNotBlank()) add(LyricsQuery(title, artist, album))
        add(LyricsQuery(title, artist, ""))
        val firstSegment = artist.split(",").firstOrNull()?.trim()?.takeIf { it.isNotBlank() && it != artist }
        if (firstSegment != null) add(LyricsQuery(title, firstSegment, ""))
    }
    if (isCover) {
        extractedOriginalArtist?.takeIf { it.isNotBlank() && !artistsMatch(it, this@queries) }
            ?.let { add(LyricsQuery(title, it, "")) }
        add(LyricsQuery(title, "", ""))
    }
}

internal fun evaluateLyricsCandidate(
    candidateTitle: String,
    candidateArtist: String,
    candidateDurationMs: Long?,
    lookup: LyricsLookup,
    synced: Boolean = false,
    candidateAlbum: String = "",
): LyricsCandidateEvaluation {
    val title = normalizeLyricsKey(lyricsTitle(candidateTitle, candidateArtist))
    val strong = artistsMatch(candidateArtist, lookup)
    val diff = if (candidateDurationMs != null && candidateDurationMs > 0 && lookup.durationMs > 0) {
        abs(candidateDurationMs - lookup.durationMs)
    } else null
    val tolerance = if (strong || lookup.isCover) 8_000L else 4_000L
    // Unknown duration on either side is a scoring penalty, not a rejection.
    if (title.isEmpty() || title != normalizeLyricsKey(lookup.title) || (diff != null && diff > tolerance)) {
        return LyricsCandidateEvaluation(false, -1, !strong, diff, strong)
    }
    // Each tier outweighs both the duration penalty and the sync preference.
    val tier = when {
        strong && lookup.album.isNotBlank() && normalizeLyricsKey(candidateAlbum) == normalizeLyricsKey(lookup.album) -> 4
        strong -> 3
        lookup.isCover && !lookup.extractedOriginalArtist.isNullOrBlank() &&
            artistKey(candidateArtist) == artistKey(lookup.extractedOriginalArtist) -> 2
        else -> 1
    }
    val score = tier * 100_000 - (diff ?: 5_000L).toInt() + if (synced && strong) 1_000 else 0
    return LyricsCandidateEvaluation(true, score, !strong || diff == null, diff, strong)
}

internal data class LyricsCandidate<T>(
    val title: String, val artist: String, val album: String, val durationMs: Long?,
    val payload: T, val synced: Boolean = false,
)

internal data class LyricsMatch<T>(val candidate: LyricsCandidate<T>, val evaluation: LyricsCandidateEvaluation)

/** A weak non-cover needs a clear lead over other recordings, not merely a synced result. */
internal fun <T> LyricsLookup.bestMatch(candidates: List<LyricsCandidate<T>>): LyricsMatch<T>? {
    val ranked = candidates.mapNotNull { candidate ->
        val score = evaluateLyricsCandidate(candidate.title, candidate.artist, candidate.durationMs, this,
            candidate.synced, candidate.album)
        if (score.accepted) LyricsMatch(candidate, score) else null
    }.sortedByDescending { it.evaluation.score }
    val first = ranked.firstOrNull() ?: return null
    if (!isCover && first.evaluation.lowConfidence) {
        // Reject a weak winner only when another title-matching recording is
        // strictly closer in duration (a genuinely closer alternative exists).
        // Unknown-duration winners have no measurable closer rival and stand.
        val firstDiff = first.evaluation.durationDiffMs
        val target = normalizeLyricsKey(title)
        if (firstDiff != null && candidates.any { other ->
            other !== first.candidate && other.durationMs != null && other.durationMs > 0 &&
                abs(other.durationMs - durationMs) <= firstDiff &&
                normalizeLyricsKey(lyricsTitle(other.title, other.artist)) == target
        }) return null
    }
    return first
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
    if (durationMs <= 0L || lastCueMs < 0L) return true
    if (lastCueMs - durationMs > 15_000L) return false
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

internal const val LYRICS_MATCHER_VERSION = 3
