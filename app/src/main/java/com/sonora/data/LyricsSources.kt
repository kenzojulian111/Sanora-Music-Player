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
    Better("betterlyrics", "BetterLyrics"), Kugou("kugou", "KuGou"), Genius("genius", "Genius")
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

private fun betterLyrics(raw: String): String {
    val body = if (raw.trimStart().startsWith("{")) {
        val json = JSONObject(raw)
        listOf("ttml", "ttmlContent", "syncedLyrics", "lyrics", "lrc").firstNotNullOf { json.opt(it) as? String }
    } else raw
    if (!body.trimStart().startsWith("<")) return body.also { require(LrcParser.parse(it).isNotEmpty()) }
    val paragraph = Regex("""<p\b[^>]*\bbegin=["']([^"']+)["'][^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
    return paragraph.findAll(body).joinToString("\n") { m ->
        val seconds = m.groupValues[1].removeSuffix("s").split(':').fold(0.0) { acc,v -> acc*60 + v.toDouble() }
        timedLine(Math.round(seconds*1000), Html.fromHtml(m.groupValues[2], Html.FROM_HTML_MODE_COMPACT).toString())
    }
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
                val row = rows.getJSONObject(i)
                timedLine(row.getLong("time"),row.getString("text"))
            }
        }
        LyricsSource.Better -> betterLyrics(get("https://lyrics-api.boidu.dev/getLyrics", "s" to track.title,
            "a" to track.artist, "d" to seconds, "al" to track.album))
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
