package com.sonora.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class OfflineLyrics(
    val source: LyricsSource = LyricsSource.Local,
    val lines: List<LyricLine> = emptyList(),
    val romanized: Map<Int,String> = emptyMap(),
    val lowConfidence: Boolean = false,
) {
    val synced get() = lines.firstOrNull()?.timeMs?.let { it >= 0 } == true
    val hasTrueWordSync get() = lines.any { it.hasTrueWordSync }
}

// Keep invalidation and commits atomic across the player and the separate lockscreen Activity.
// Network requests and automatic romanization never hold a lock.
private val cacheLocks = Array(16) { Mutex() }
private fun cacheLock(id: String) = cacheLocks[id.hashCode() and (cacheLocks.size - 1)]

/** null means automatic matching is allowed. Empty content is an explicit stop, never a fallback. */
internal suspend fun LibraryDao.prepareLyrics(
    store: LyricsOverrideStore, track: Track, romaji: Boolean = false, furigana: Boolean = false,
): OfflineLyrics? = withContext(Dispatchers.IO) {
    cacheLock(track.id).withLock {
        val meta = store.meta(track.id)
        when {
            meta.isNone -> OfflineLyrics()
            meta.isManual -> {
                val raw = store.readManualLyrics(track.id) ?: return@withLock OfflineLyrics()
                loadLyrics(track.copy(lyrics = raw), LyricsSource.Local, romaji = romaji, furigana = furigana)
            }
            else -> {
                if (meta.matcherVersion < LYRICS_MATCHER_VERSION) {
                    invalidateLyrics(track.id)
                    store.markAutoMatched(track.id)
                }
                null
            }
        }
    }
}

internal suspend fun LibraryDao.replaceLyrics(
    store: LyricsOverrideStore, trackId: String, raw: String?, sourceId: String?,
) = withContext(Dispatchers.IO) {
    cacheLock(trackId).withLock {
        // Invalidate before switching modes: a cancelled write must not expose stale readings.
        invalidateLyrics(trackId)
        when (sourceId) {
            null -> store.clearOverride(trackId)
            "none" -> store.setNone(trackId)
            else -> store.saveManualLyrics(trackId, requireNotNull(raw), sourceId)
        }
    }
}

/** Provider try-order for automatic detection: word-synced sources first, plain-text last. */
internal val autoLyricsOrder = listOf(
    LyricsSource.Plus, LyricsSource.LrcRed, LyricsSource.Bini, LyricsSource.PaxSenix,
    LyricsSource.Better, LyricsSource.Portato, LyricsSource.Musixmatch,
    LyricsSource.Lrclib, LyricsSource.Kugou, LyricsSource.Genius,
)

/**
 * Normal playback prefers local and cached lyrics. An explicit title search must
 * query providers, even if a different recording is already saved for this track.
 */
internal suspend fun LibraryDao.loadLyricsAuto(
    track: Track,
    romaji: Boolean = false,
    furigana: Boolean = false,
    refresh: Boolean = false,
    lookup: LyricsLookup = LyricsLookup.fromTrack(track),
    store: LyricsOverrideStore? = null,
): OfflineLyrics {
    if (!refresh) {
        val local = loadLyrics(track, LyricsSource.Local, romaji = romaji, furigana = furigana, lookup = lookup, store = store)
        if (local.lines.any { it.text.isNotBlank() }) return local
    }
    // Providers race in parallel with a per-provider timeout: one slow or
    // dead source must not starve the rest of the queue (LRCLIB sits last).
    val outcomes = coroutineScope {
        autoLyricsOrder.map { source ->
            async {
                try {
                    withTimeoutOrNull(6_000L) {
                        loadLyrics(track, source, fetch = true, romaji = romaji, refresh = refresh, furigana = furigana, lookup = lookup, store = store)
                    } to null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    null to failure
                }
            }
        }.awaitAll()
    }
    val loaded = outcomes.mapNotNull { it.first }.filter { it.lines.any { l -> l.text.isNotBlank() } }
    val lastError = outcomes.firstNotNullOfOrNull { it.second }
    return loaded.firstOrNull { !it.lowConfidence && it.hasTrueWordSync }
        ?: loaded.maxByOrNull { it.matchRank }
        ?: throw (lastError ?: error("No lyrics found"))
}

private val OfflineLyrics.matchRank: Int
    get() = (if (lowConfidence) 0 else 3) + when {
        hasTrueWordSync -> 2
        synced -> 1
        else -> 0
    }

internal fun lyricLines(raw: String): List<LyricLine> {
    if (!LrcParser.accepts(raw)) return emptyList()
    val synced = LrcParser.parse(raw)
    if (synced.isNotEmpty()) return synced
    return raw.lineSequence().map(String::trim).filter { it.isNotEmpty() && it.length <= 16_384 }
        .take(10_000).map { LyricLine(-1, it) }.toList()
}

internal suspend fun LibraryDao.loadLyrics(
    track: Track, source: LyricsSource, fetch: Boolean = false, romaji: Boolean = false,
    refresh: Boolean = false, furigana: Boolean = false,
    lookup: LyricsLookup = LyricsLookup.fromTrack(track),
    store: LyricsOverrideStore? = null,
) = withContext(Dispatchers.IO) {
    val cached = cachedLyrics(track.id, source.id)?.takeIf { source != LyricsSource.Local || it.rawLyrics == track.lyrics }
    val result = when {
        cached != null && !refresh -> LyricsResult(cached.rawLyrics, store?.isLowConfidence(track.id, source.id) == true)
        source == LyricsSource.Local -> LyricsResult(track.lyrics.orEmpty())
        fetch -> fetchLyricsMatch(track, source, lookup)
        else -> error("Unavailable offline")
    }
    val raw = result.raw
    val lines = lyricLines(raw)
    if (lines.none { it.text.isNotBlank() }) return@withContext OfflineLyrics(source)
    val restored = cached?.takeIf { it.rawLyrics == raw }?.let { row -> runCatching {
        val saved = JSONObject(row.romajiJson)
        val json = saved.optJSONArray("ipadic-v2") ?: if (lines.none { it.marks.isNotEmpty() })
            saved.getJSONArray("ipadic") else return@runCatching null
        buildMap<Int, String> { for (i in 0 until json.length()) {
            val item = json.getJSONObject(i)
            put(item.getInt("index"), item.getString("text"))
        } }
    }.getOrNull() }
    val romanized = restored ?: if (romaji) withContext(Dispatchers.Default) {
        buildMap { lines.forEachIndexed { index,line ->
            val text=JapaneseRomajiConverter.convert(line.text)
            if(text!=line.text) put(index,text)
        } }
    } else emptyMap()
    if (cached?.rawLyrics != raw || refresh || (romaji && restored == null)) {
        val json = JSONArray()
        romanized.forEach { (index,text) -> json.put(JSONObject().put("index",index).put("text",text)) }
        val payload = if (romaji) JSONObject().put("ipadic-v2",json).toString() else cached?.takeIf { it.rawLyrics == raw }?.romajiJson.orEmpty()
        val rawSize = raw.toByteArray().size
        if (rawSize < 1_800_000) {
            val readings = payload.takeIf { rawSize + it.toByteArray().size < 1_800_000 }.orEmpty()
            val row = CachedLyricsEntity(track.id, source.id, raw, readings, System.currentTimeMillis())
            if (store == null) putCachedLyrics(row) else cacheLock(track.id).withLock {
                val current = store.meta(track.id)
                // A slow provider request may complete after a manual replacement or opt-out.
                if (!current.isManual && !current.isNone) {
                    putCachedLyrics(row)
                    store.setLowConfidence(track.id, source.id, result.lowConfidence)
                }
            }
        } else if (source != LyricsSource.Local) error("Lyrics too large for offline storage")
    }
    val overrides = if (furigana || romaji) readings(track.id).associate { it.token to it.kana } else emptyMap()
    val display = if (!furigana && overrides.isEmpty()) romanized else withContext(Dispatchers.Default) {
        buildMap { lines.forEachIndexed { index,line ->
            val text=JapaneseRomajiConverter.convert(line.text, overrides, furigana)
            if(text!=line.text) put(index,text)
        } }
    }
    OfflineLyrics(source, lines, display, result.lowConfidence)
}
