package com.sonora.data

import android.text.Html
import androidx.core.net.toUri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.Locale

internal enum class LyricsSource(val id: String, val label: String) {
    Local("local", "Local .lrc / Embedded"), Lrclib("lrclib", "LRCLIB"), Plus("lyricsplus", "LyricsPlus"),
    Better("betterlyrics", "BetterLyrics"), Portato("portato", "BetterLyrics Portato"), Unison("unison", "Unison"),
    Kugou("kugou", "KuGou"), Genius("genius", "Genius")
}

private fun get(url: String, vararg params: Pair<String,String>): String {
    val uri = url.toUri().buildUpon().apply { params.forEach { (k,v) -> appendQueryParameter(k,v) } }
    val connection = URL(uri.toString()).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5000
        connection.readTimeout = 8000
        connection.setRequestProperty("User-Agent", "SONORA/1.0 (Android music player)")
        return connection.inputStream.bufferedReader().use { reader ->
            val chunk = CharArray(8192)
            buildString {
                while (true) {
                    val n = reader.read(chunk)
                    if (n < 0) break
                    require(length + n <= 2_097_152)
                    append(chunk, 0, n)
                }
            }
        }
    } finally { connection.disconnect() }
}

internal fun timedLine(ms: Long, text: String): String {
    require(ms >= 0)
    return String.format(Locale.ROOT,"[%02d:%02d.%03d]%s",ms/60000,ms/1000%60,ms%1000,text.trim())
}

// Keep timing in enhanced LRC so the Room entry can be read without the provider.
private fun mark(ms: Long) = String.format(Locale.ROOT, "<%02d:%02d.%03d>", ms/60000, ms/1000%60, ms%1000)

internal fun plusLine(row: JSONObject): String {
    val units = row.optJSONArray("syllabus") ?: row.optJSONArray("syllables")
    val start = row.getLong("time")
    if (units == null || units.length() == 0) return timedLine(start, row.getString("text"))
    var first = start
    val body = buildString {
        for (index in 0 until units.length()) {
            val unit = units.getJSONObject(index)
            val time = unit.optLong("time", -1)
            if (time < 0) return timedLine(start, row.getString("text"))
            if (index == 0) first = minOf(first, time)
            append(mark(time)).append(unit.getString("text"))
            val duration = unit.optLong("duration")
            if (duration > 0 && duration <= Long.MAX_VALUE - time) append(mark(time + duration))
        }
    }
    return timedLine(first, body)
}

private fun ttmlTime(value: String): Long {
    if (value.endsWith("ms")) return value.dropLast(2).toLong()
    val seconds = value.removeSuffix("s").split(':').fold(0.0) { acc,v -> acc*60 + v.toDouble() }
    require(seconds.isFinite() && seconds >= 0)
    return Math.round(seconds*1000)
}

private fun portatoLyrics(raw: String): String {
    // XML parsers normalize attribute newlines to spaces, losing QRC line breaks.
    val content = raw.substringAfter("LyricContent=\"").substringBefore('"')
    val row = Regex("""^\[(\d{1,8}),\d{1,8}]""")
    val stamp = Regex("""\((\d{1,8}),(\d{1,8})\)""")
    return content.lineSequence().mapNotNull { line ->
        val header = row.find(line) ?: return@mapNotNull null
        var cursor = header.range.last + 1
        val body = buildString {
            for (word in stamp.findAll(line, cursor)) {
                val start = word.groupValues[1].toLong()
                append(mark(start)).append(line, cursor, word.range.first)
                append(mark(start + word.groupValues[2].toLong()))
                cursor = word.range.last + 1
            }
            append(line, cursor, line.length)
        }
        timedLine(header.groupValues[1].toLong(), body.replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&"))
    }.joinToString("\n")
}

internal fun betterLyrics(raw: String): String {
    val body = if (raw.trimStart().startsWith("{")) {
        val json = JSONObject(raw)
        listOf("ttml", "ttmlContent", "syncedLyrics", "lyrics", "lrc").firstNotNullOf { json.opt(it) as? String }
    } else raw
    if ("LyricContent=\"" in body) return portatoLyrics(body)
    if (!body.trimStart().startsWith("<")) return body.also { require(LrcParser.parse(it).isNotEmpty()) }
    val parser = android.util.Xml.newPullParser()
    parser.setInput(body.reader())
    val rows = mutableListOf<String>()
    val line = StringBuilder()
    var start: Long? = null
    val ends = mutableMapOf<Int, Long>()
    while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
        when (parser.eventType) {
            org.xmlpull.v1.XmlPullParser.START_TAG -> when (parser.name) {
                "p" -> {
                    start = parser.getAttributeValue(null, "begin")?.let(::ttmlTime)
                    line.clear()
                }
                "span" -> if (start != null) {
                    parser.getAttributeValue(null, "begin")?.let { line.append(mark(ttmlTime(it))) }
                    parser.getAttributeValue(null, "end")?.let { ends[parser.depth] = ttmlTime(it) }
                }
            }
            org.xmlpull.v1.XmlPullParser.TEXT -> if (start != null) line.append(parser.text.replace('\n',' '))
            org.xmlpull.v1.XmlPullParser.END_TAG -> when (parser.name) {
                "p" -> { start?.let { rows.add(timedLine(it, line.toString())) }; start = null }
                "span" -> ends.remove(parser.depth)?.let { line.append(mark(it)) }
            }
        }
    }
    return rows.joinToString("\n")
}

internal fun fetchLyrics(track: Track, source: LyricsSource): String {
    val seconds = (track.durationMs/1000).toString()
    val query = track.artist + " " + track.title
    return when (source) {
        LyricsSource.Local -> track.lyrics.orEmpty()
        LyricsSource.Lrclib -> {
            val json = try {
                JSONObject(get("https://lrclib.net/api/get", "track_name" to track.title,
                    "artist_name" to track.artist, "album_name" to track.album, "duration" to seconds))
            } catch (_:java.io.FileNotFoundException) {
                val results=org.json.JSONArray(get("https://lrclib.net/api/search", "track_name" to track.title,"artist_name" to track.artist))
                (0 until results.length()).map {results.getJSONObject(it)}.first {
                    it.optString("trackName").equals(track.title,true) && (track.durationMs<=0 || kotlin.math.abs(it.optLong("duration")-track.durationMs/1000)<=5)
                }
            }
            (json.opt("syncedLyrics") as? String)?.takeIf { it.isNotBlank() } ?: json.getString("plainLyrics")
        }
        LyricsSource.Plus -> {
            val rows = JSONObject(get("https://lyricsplus.prjktla.my.id/v2/lyrics/get", "title" to track.title,
                "artist" to track.artist, "album" to track.album, "duration" to seconds)).getJSONArray("lyrics")
            (0 until rows.length()).joinToString("\n") { i ->
                plusLine(rows.getJSONObject(i))
            }
        }
        LyricsSource.Better, LyricsSource.Portato -> {
            val path = if (source == LyricsSource.Portato) "qq/getLyrics" else "getLyrics"
            betterLyrics(get("https://lyrics-api.boidu.dev/$path", "s" to track.title,
                "a" to track.artist, "d" to seconds, "al" to track.album))
        }
        LyricsSource.Unison -> {
            val json = JSONObject(get("https://unison.boidu.dev/lyrics", "song" to track.title,
                "artist" to track.artist, "duration" to seconds, "album" to track.album))
            require(json.optBoolean("success"))
            val data = json.getJSONObject("data")
            val text = data.getString("lyrics")
            if (data.optString("syncType").equals("plain", true)) text else betterLyrics(text)
        }
        LyricsSource.Kugou -> {
            val hit = JSONObject(get("https://lyrics.kugou.com/search", "ver" to "1", "man" to "yes", "client" to "pc",
                "keyword" to query, "duration" to track.durationMs.toString())).getJSONArray("candidates").getJSONObject(0)
            val data = JSONObject(get("https://lyrics.kugou.com/download", "fmt" to "lrc", "charset" to "utf8",
                "client" to "pc", "ver" to "1", "id" to hit.getString("id"), "accesskey" to hit.getString("accesskey")))
            Base64.getMimeDecoder().decode(data.getString("content")).decodeToString()
        }
        LyricsSource.Genius -> {
            val sections = JSONObject(get("https://genius.com/api/search/multi", "q" to query))
                .getJSONObject("response").getJSONArray("sections")
            val songs = (0 until sections.length()).map { sections.getJSONObject(it) }.first { it.optString("type") == "song" }
            val path = songs.getJSONArray("hits").getJSONObject(0).getJSONObject("result").getString("path")
            require(path.startsWith('/'))
            val page = get("https://genius.com$path")
            Regex("""<div[^>]*data-lyrics-container="true"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(page).joinToString("\n") { Html.fromHtml(it.groupValues[1], Html.FROM_HTML_MODE_COMPACT).toString() }
        }
    }.trim().also { require(it.isNotBlank() && it != "null" && it.length <= 1_048_576) }
}
