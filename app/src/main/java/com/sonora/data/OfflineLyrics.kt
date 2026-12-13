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
}

internal fun lyricLines(raw: String) = LrcParser.parse(raw).ifEmpty {
    raw.lineSequence().map(String::trim).filter { it.isNotEmpty() && it.length <= 16_384 }
        .take(10_000).map { LyricLine(-1, it) }.toList()
}

internal suspend fun LibraryDao.loadLyrics(track: Track, source: LyricsSource, fetch: Boolean = false, romaji:Boolean=false) = withContext(Dispatchers.IO) {
    val cached = cachedLyrics(track.id, source.id)?.takeIf { source != LyricsSource.Local || it.rawLyrics == track.lyrics }
    val raw = cached?.rawLyrics ?: when {
        source == LyricsSource.Local -> track.lyrics.orEmpty()
        fetch -> fetchLyrics(track, source)
        else -> error("Unavailable offline")
    }
    val lines = lyricLines(raw)
    if (lines.isEmpty()) return@withContext OfflineLyrics(source)
    val restored = cached?.let { row -> runCatching {
        val json = JSONObject(row.romajiJson).getJSONArray("ipadic")
        buildMap { for (i in 0 until json.length()) {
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
    if (cached==null || (romaji && restored==null)) {
        val json = JSONArray()
        romanized.forEach { (index,text) -> json.put(JSONObject().put("index",index).put("text",text)) }
        val payload=if(romaji) JSONObject().put("ipadic",json).toString() else ""
        if(raw.toByteArray().size+payload.toByteArray().size<1_800_000)
            putCachedLyrics(CachedLyricsEntity(track.id, source.id, raw, payload, System.currentTimeMillis()))
    }
    OfflineLyrics(source, lines, romanized)
}
