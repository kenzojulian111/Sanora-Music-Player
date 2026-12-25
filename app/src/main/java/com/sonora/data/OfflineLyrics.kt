package com.sonora.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class OfflineLyrics(
    val source: LyricsSource = LyricsSource.Local,
    val lines: List<LyricLine> = emptyList(),
    val romanized: Map<Int,String> = emptyMap(),
) {
    val synced get() = lines.firstOrNull()?.timeMs?.let { it >= 0 } == true
    val hasTrueWordSync get() = lines.any { it.hasTrueWordSync }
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
): OfflineLyrics {
    if (!refresh) {
        val local = loadLyrics(track, LyricsSource.Local, romaji = romaji, furigana = furigana, lookup = lookup)
        if (local.lines.any { it.text.isNotBlank() }) return local
    }
    var lastError: Exception? = null
    var lineOnlyFallback: OfflineLyrics? = null
    for (source in autoLyricsOrder) {
        try {
            val loaded = loadLyrics(track, source, fetch = true, romaji = romaji, refresh = refresh, furigana = furigana, lookup = lookup)
            if (loaded.lines.any { it.text.isNotBlank() }) {
                if (loaded.hasTrueWordSync) return loaded
                if (lineOnlyFallback == null || (!lineOnlyFallback.synced && loaded.synced)) lineOnlyFallback = loaded
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            lastError = failure
        }
    }
    return lineOnlyFallback ?: throw (lastError ?: error("No lyrics found"))
}

internal fun lyricLines(raw: String) = LrcParser.parse(raw).ifEmpty {
    raw.lineSequence().map(String::trim).filter { it.isNotEmpty() && it.length <= 16_384 }
        .take(10_000).map { LyricLine(-1, it) }.toList()
}

internal suspend fun LibraryDao.loadLyrics(
    track: Track, source: LyricsSource, fetch: Boolean = false, romaji: Boolean = false,
    refresh: Boolean = false, furigana: Boolean = false,
    lookup: LyricsLookup = LyricsLookup.fromTrack(track),
) = withContext(Dispatchers.IO) {
    val cached = cachedLyrics(track.id, source.id)?.takeIf { source != LyricsSource.Local || it.rawLyrics == track.lyrics }
    val raw = cached?.takeUnless { refresh }?.rawLyrics ?: when {
        source == LyricsSource.Local -> track.lyrics.orEmpty()
        fetch -> fetchLyrics(track, source, lookup)
        else -> error("Unavailable offline")
    }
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
    if (cached?.rawLyrics != raw || (romaji && restored==null)) {
        val json = JSONArray()
        romanized.forEach { (index,text) -> json.put(JSONObject().put("index",index).put("text",text)) }
        val payload=if(romaji) JSONObject().put("ipadic-v2",json).toString() else ""
        val rawSize = raw.toByteArray().size
        if (rawSize < 1_800_000) {
            val readings = payload.takeIf { rawSize + it.toByteArray().size < 1_800_000 }.orEmpty()
            putCachedLyrics(CachedLyricsEntity(track.id, source.id, raw, readings, System.currentTimeMillis()))
        } else if (source != LyricsSource.Local) error("Lyrics too large for offline storage")
    }
    val overrides = if (furigana || romaji) readings(track.id).associate { it.token to it.kana } else emptyMap()
    val display = if (!furigana && overrides.isEmpty()) romanized else withContext(Dispatchers.Default) {
        buildMap { lines.forEachIndexed { index,line ->
            val text=JapaneseRomajiConverter.convert(line.text, overrides, furigana)
            if(text!=line.text) put(index,text)
        } }
    }
    OfflineLyrics(source, lines, display)
}
