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
    Better("betterlyrics", "BetterLyrics"), Portato("portato", "BetterLyrics Portato"),
    LrcRed("lrcred", "lrc.red"), Bini("binilyrics", "BiniLyrics"), PaxSenix("paxsenix", "PaxSenix"),
    Unison("unison", "Unison"), Musixmatch("musixmatch", "Musixmatch"),
    YouTubeMusic("ytmusic", "YouTube Music"), YouTubeTranscript("yttranscript", "YouTube captions"),
    Kugou("kugou", "KuGou"), Genius("genius", "Genius")
}

private fun get(url: String, vararg params: Pair<String,String>, headers: Map<String, String> = emptyMap()): String {
    val uri = url.toUri().buildUpon().apply { params.forEach { (k,v) -> appendQueryParameter(k,v) } }
    val connection = URL(uri.toString()).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5000
        connection.readTimeout = 8000
        connection.setRequestProperty("User-Agent", "SONORA/1.0 (Android music player)")
        headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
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

private fun com.google.gson.JsonArray.getOrNull(index: Int): com.google.gson.JsonElement? =
    if (index in 0 until size()) get(index) else null

// ---- Additional providers: lrc.red, BiniLyrics, PaxSenix, Musixmatch, YouTube ----

/** Raw HTTP GET with a browser identity, for providers that refuse scripted agents. */
private fun httpGetRaw(url: String, cookie: String? = null): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5000
        connection.readTimeout = 8000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
        connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        if (cookie != null) connection.setRequestProperty("Cookie", cookie)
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

private fun postJson(url: String, body: String, headers: Map<String, String> = emptyMap()): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5000
        connection.readTimeout = 8000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
        connection.setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return connection.inputStream.bufferedReader().use { reader ->
            val chunk = CharArray(8192)
            buildString {
                while (true) {
                    val n = reader.read(chunk)
                    if (n < 0) break
                    require(length + n <= 4_194_304)
                    append(chunk, 0, n)
                }
            }
        }
    } finally { connection.disconnect() }
}

// ---- lrc.red: Apple TTML filed by ISRC, with a matched free-text search ----

private val LRC_RED_ISRC = Regex("""[A-Z]{2}[A-Z0-9]{3}\d{7}""")
private val LRC_BRACKETED = Regex("""[(\[][^)\]]*[)\]]""")
private val LRC_MARKS = Regex("""\p{Mn}+""")
private val LRC_SPACES = Regex("""\s+""")
private val LRC_ARTIST_SEPARATORS = Regex(
    """\s*(?:,|&|;|/|\s+and\s+|\s+x\s+|\s+with\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*""", RegexOption.IGNORE_CASE,
)
private val LRC_VERSION_WORDS = setOf(
    "live", "remix", "remixed", "mix", "acoustic", "unplugged", "instrumental",
    "karaoke", "cappella", "acapella", "demo", "edit", "version", "cover",
    "sped", "slowed", "reverb", "nightcore", "lofi", "orchestral", "extended",
)

private fun lrcNormalized(value: String): String =
    java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
        .replace(LRC_MARKS, "").lowercase(Locale.ROOT)
        .map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
        .replace(LRC_SPACES, " ").trim()

private fun lrcCoreOf(title: String): String =
    lrcNormalized(title.replace(LRC_BRACKETED, " ").substringBefore(" - ")).ifEmpty { lrcNormalized(title) }

private fun lrcVersionOf(title: String): Set<String> {
    val extras = LRC_BRACKETED.findAll(title).joinToString(" ") { it.value } + " " + title.substringAfter(" - ", "")
    return lrcNormalized(extras).split(' ').filter { it in LRC_VERSION_WORDS }.toSet()
}

private fun lrcArtistsOf(artist: String): Set<String> =
    artist.split(LRC_ARTIST_SEPARATORS).map(::lrcNormalized).filter { it.isNotEmpty() }.toSet()

/** The lrc.red hit that is this recording, or null if none of them is sure to be. */
internal fun lrcRedBest(hits: org.json.JSONArray, title: String, artist: String, durationMs: Long): JSONObject? {
    val wantedTitle = lrcCoreOf(title)
    val wantedVersion = lrcVersionOf(title)
    val wantedArtists = lrcArtistsOf(artist)
    val seconds = durationMs / 1000.0
    var bestHit: JSONObject? = null
    var bestDistance = Double.MAX_VALUE
    for (i in 0 until hits.length()) {
        val hit = hits.optJSONObject(i) ?: continue
        val isrc = hit.optString("isrc").uppercase(Locale.ROOT)
        if (!LRC_RED_ISRC.matches(isrc)) continue
        val name = hit.optString("title")
        if (name.isBlank() || lrcCoreOf(name) != wantedTitle) continue
        if (lrcVersionOf(name) != wantedVersion) continue
        if (wantedArtists.isNotEmpty() && lrcArtistsOf(hit.optString("artist")).none { it in wantedArtists }) continue
        val distance = if (durationMs > 0 && hit.has("duration")) kotlin.math.abs(hit.optDouble("duration") - seconds) else 0.0
        if (distance > 3.0) continue
        if (distance < bestDistance) { bestDistance = distance; bestHit = hit }
    }
    return bestHit
}

private fun lrcRedLyrics(track: Track): String {
    val query = (track.title + " " + track.artist).trim()
    val hits = JSONObject(get("https://lrc.red/search.json", "q" to query)).optJSONArray("hits")
        ?: error("No lrc.red hits")
    val best = lrcRedBest(hits, track.title, track.artist, track.durationMs) ?: error("No sure lrc.red match")
    val isrc = best.getString("isrc").uppercase(Locale.ROOT)
    return betterLyrics(get("https://lrc.red/s/$isrc.ttml"))
}

// ---- BiniLyrics: the same Apple catalogue, matched by recording ----

private fun biniLyrics(track: Track): String {
    val params = mutableListOf("track" to track.title, "artist" to track.artist)
    if (track.album.isNotBlank()) params += "album" to track.album
    val seconds = track.durationMs / 1000
    if (seconds > 0) params += "duration" to seconds.toString()
    val results = JSONObject(get("https://lyrics-api.binimum.org/", *params.toTypedArray())).optJSONArray("results")
        ?: error("No BiniLyrics match")
    val hit = results.optJSONObject(0) ?: error("No BiniLyrics match")
    val document = hit.optString("lyricsUrl").takeIf { it.isNotBlank() } ?: error("No BiniLyrics document")
    return betterLyrics(get(document))
}

// ---- PaxSenix: keyless Apple Music lyrics through the public proxy ----

private var cachedAppleToken: String? = null

private fun appleToken(): String? {
    cachedAppleToken?.let { return it }
    val page = try { get("https://music.apple.com/us/new") } catch (_: Exception) { return null }
    val scriptPath = Regex("""/assets/index~[^"]+\.js""").find(page)?.value ?: return null
    val script = try { get("https://music.apple.com$scriptPath") } catch (_: Exception) { return null }
    val token = Regex("""eyJ[A-Za-z0-9_-]+\.eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""").find(script)?.value
    cachedAppleToken = token
    return token
}

private fun textScore(candidate: String, wanted: String, exact: Int, partial: Int): Int = when {
    candidate.isBlank() || wanted.isBlank() -> 0
    candidate.equals(wanted, ignoreCase = true) -> exact
    candidate.contains(wanted, ignoreCase = true) || wanted.contains(candidate, ignoreCase = true) -> partial
    else -> 0
}

/** PaxSenix's structured Apple payload (syllables with stamps) as enhanced LRC, when it has one. */
internal fun appleTimedLyrics(raw: String): String? {
    val root = runCatching { com.google.gson.JsonParser.parseString(raw) }.getOrNull() ?: return null
    fun findContent(element: com.google.gson.JsonElement): com.google.gson.JsonArray? = when {
        element.isJsonObject -> element.asJsonObject.getAsJsonArray("content")
            ?.takeIf { array -> array.any { it.isJsonObject && it.asJsonObject.has("timestamp") } }
            ?: element.asJsonObject.entrySet().firstNotNullOf { (_, v) -> findContent(v) }
        element.isJsonArray -> element.asJsonArray.firstNotNullOf { findContent(it) }
        else -> null
    }
    val content = findContent(root) ?: return null
    val lines = content.mapIndexedNotNull { index, rowElement ->
        val row = rowElement.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
        val start = row.get("timestamp")?.takeIf { it.isJsonPrimitive }?.asLong ?: return@mapIndexedNotNull null
        val wordRows = row.getAsJsonArray("text") ?: return@mapIndexedNotNull null
        val nextLine = content.getOrNull(index + 1)?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("timestamp")?.takeIf { it.isJsonPrimitive }?.asLong
        val body = buildString {
            wordRows.forEachIndexed { wordIndex, wordElement ->
                val word = wordElement.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEachIndexed
                val text = word.get("text")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@forEachIndexed
                val wordStart = word.get("timestamp")?.takeIf { it.isJsonPrimitive }?.asLong
                val joinsNext = word.get("part")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean == true
                if (wordStart != null) append(mark(wordStart))
                append(text)
                val wordEnd = word.get("endtime")?.takeIf { it.isJsonPrimitive }?.asLong
                    ?: (wordRows.getOrNull(wordIndex + 1) as? com.google.gson.JsonObject)
                        ?.get("timestamp")?.takeIf { it.isJsonPrimitive }?.asLong
                    ?: nextLine
                if (wordStart != null && wordEnd != null && wordEnd > wordStart) append(mark(wordEnd))
                if (!joinsNext) append(' ')
            }
        }.trim()
        if (body.isBlank()) null else timedLine(start, body)
    }
    return lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

private fun paxSenixLyrics(track: Track): String {
    val token = appleToken() ?: error("Apple token unavailable")
    val search = JSONObject(
        get(
            "https://amp-api.music.apple.com/v1/catalog/us/search",
            "term" to (track.title + " " + track.artist).trim(),
            "types" to "songs", "limit" to "10", "l" to "en-US",
            headers = mapOf("Authorization" to "Bearer $token"),
        )
    )
    val data = search.optJSONObject("results")?.optJSONObject("songs")?.optJSONArray("data")
        ?: error("No Apple Music candidates")
    var bestId: String? = null
    var bestScore = -1
    for (i in 0 until data.length()) {
        val attrs = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
        var score = textScore(attrs.optString("name"), track.title, 20, 10) +
            textScore(attrs.optString("artistName"), track.artist, 15, 5)
        val candidateMs = attrs.optLong("durationInMillis")
        if (track.durationMs > 0 && candidateMs > 0) {
            score += when {
                kotlin.math.abs(candidateMs - track.durationMs) < 3_000 -> 10
                kotlin.math.abs(candidateMs - track.durationMs) < 10_000 -> 5
                else -> 0
            }
        }
        if (score > bestScore) { bestScore = score; bestId = attrs.optString("id") }
    }
    if (bestId.isNullOrBlank() || bestScore < 10) error("No sure Apple Music match")
    val raw = get("https://lyrics.paxsenix.org/apple-music/lyrics", "id" to bestId, "ttml" to "true")
    return appleTimedLyrics(raw) ?: betterLyrics(raw)
}

// ---- Musixmatch: signed web API, rich-sync preferred over line subtitles ----

private const val MXM_BASE = "https://apic.musixmatch.com/ws/1.1"
private const val MXM_APP_ID = "mobile-app-v1.0"
private const val MXM_FALLBACK_SECRET = "f09016176ba43a1cfd1031fbd6b3d26c"
private val mxmGuid = java.util.UUID.randomUUID().toString()
private var mxmSecret: String? = null
private var mxmToken: String? = null

private fun mxmSecret(): String {
    mxmSecret?.let { return it }
    val secret = try {
        val page = httpGetRaw("https://www.musixmatch.com/search", cookie = "mxm_bab=AB")
        val script = Regex("""src=["']([^"']*/_next/static/chunks/pages/_app-[^"']+\.js)["']""", RegexOption.IGNORE_CASE)
            .find(page)?.groupValues?.get(1) ?: error("app script not found")
        val js = httpGetRaw("https://www.musixmatch.com$script", cookie = "mxm_bab=AB")
        val encoded = Regex("""from\(\s*["']([^"']+)["']\s*\.split""").find(js)?.groupValues?.get(1)
            ?: error("signing key not found")
        String(Base64.getDecoder().decode(encoded.reversed()), Charsets.UTF_8).takeIf { it.isNotBlank() }
            ?: error("empty signing key")
    } catch (_: Exception) {
        MXM_FALLBACK_SECRET
    }
    mxmSecret = secret
    return secret
}

private fun mxmSign(url: String, secret: String): String {
    val normalized = url.replace("%20", "+").replace(" ", "+")
    val date = java.text.SimpleDateFormat("yyyyMMdd", Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
    val mac = javax.crypto.Mac.getInstance("HmacSHA256")
    mac.init(javax.crypto.spec.SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    val signature = Base64.getEncoder().encodeToString(mac.doFinal("$normalized$date".toByteArray(Charsets.UTF_8)))
    return "$normalized&signature=${java.net.URLEncoder.encode(signature, "UTF-8")}&signature_protocol=sha256"
}

private fun mxmApiGet(build: (String) -> String): String? {
    fun attempt(): String? {
        val secret = mxmSecret()
        val token = mxmToken ?: mxmFetchToken(secret)?.also { mxmToken = it } ?: return null
        return httpGetRaw(mxmSign(build(token), secret))
    }
    val first = runCatching { attempt() }.getOrNull()
    val unauthorized = first?.let { body ->
        runCatching {
            val header = JSONObject(body).optJSONObject("message")?.optJSONObject("header")
            header?.optInt("status_code")?.let { it == 401 || it == 402 } == true
        }.getOrDefault(false)
    } == true
    if (first != null && !unauthorized) return first
    mxmToken = null
    mxmSecret = null
    return runCatching { attempt() }.getOrNull()
}

private fun mxmFetchToken(secret: String): String? {
    val body = httpGetRaw(mxmSign("$MXM_BASE/token.get?app_id=$MXM_APP_ID&guid=$mxmGuid&format=json", secret))
    return JSONObject(body).optJSONObject("message")?.optJSONObject("body")?.optString("user_token")
        ?.takeIf { it.isNotBlank() }
}

/** Musixmatch rich-sync entries as enhanced LRC (per-fragment marks). */
internal fun mxmRichSyncToLrc(body: String): String {
    val rows = runCatching { org.json.JSONArray(body) }.getOrNull() ?: return ""
    return buildString {
        for (i in 0 until rows.length()) {
            val entry = rows.optJSONObject(i) ?: continue
            val start = (entry.optDouble("ts", 0.0) * 1000).toLong()
            val end = maxOf(start, (entry.optDouble("te", 0.0) * 1000).toLong())
            val fragments = entry.optJSONArray("l") ?: org.json.JSONArray()
            val text = buildString {
                for (f in 0 until fragments.length()) {
                    val fragment = fragments.optJSONObject(f) ?: continue
                    val fragStart = maxOf(start, (entry.optDouble("ts", 0.0) * 1000).toLong() + (fragment.optDouble("o", 0.0) * 1000).toLong())
                    val nextStart = fragments.optJSONObject(f + 1)
                        ?.let { (entry.optDouble("ts", 0.0) * 1000).toLong() + (it.optDouble("o", 0.0) * 1000).toLong() }
                    append(mark(fragStart))
                    append(fragment.optString("c"))
                    val fragEnd = nextStart ?: end
                    if (fragEnd > fragStart) append(mark(fragEnd))
                }
            }.trim()
            val plain = entry.optString("text").trim()
            if (text.isNotBlank() || plain.isNotBlank()) {
                append(timedLine(start, text.ifBlank { plain })).append('\n')
            }
        }
    }.trim()
}

/** Musixmatch `mxm` subtitle JSON as plain timed LRC, for the fallback path. */
internal fun mxmSubtitleToLrc(body: String): String {
    val rows = runCatching { org.json.JSONArray(body) }.getOrNull() ?: return ""
    return buildString {
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val text = row.optString("text")
            if (text.isBlank()) continue
            val totalMs = (row.optJSONObject("time")?.optDouble("total", 0.0) ?: 0.0) * 1000
            append(timedLine(totalMs.toLong(), text)).append('\n')
        }
    }.trim()
}

private fun musixmatchLyrics(track: Track): String {
    val seconds = track.durationMs / 1000
    val searchBody = mxmApiGet { token ->
        val uri = "$MXM_BASE/track.search".toUri().buildUpon()
            .appendQueryParameter("app_id", MXM_APP_ID)
            .appendQueryParameter("format", "json")
            .appendQueryParameter("q_track", track.title)
            .appendQueryParameter("q_artist", track.artist)
            .appendQueryParameter("f_has_lyrics", "1")
            .appendQueryParameter("s_track_rating", "desc")
            .appendQueryParameter("quorum_factor", "1")
            .appendQueryParameter("page_size", "10")
            .appendQueryParameter("page", "1")
            .appendQueryParameter("usertoken", token)
            .build().toString()
        uri
    } ?: error("Musixmatch search unavailable")
    val trackList = JSONObject(searchBody).optJSONObject("message")?.optJSONObject("body")
        ?.optJSONArray("track_list") ?: error("No Musixmatch match")
    var best: JSONObject? = null
    var bestScore = Double.NEGATIVE_INFINITY
    for (i in 0 until trackList.length()) {
        val candidate = trackList.optJSONObject(i)?.optJSONObject("track") ?: continue
        val name = candidate.optString("track_name").lowercase(Locale.ROOT)
        val wanted = track.title.lowercase(Locale.ROOT)
        var score = when {
            name == wanted -> 80.0
            name.contains(wanted) || wanted.contains(name) -> 40.0
            else -> 0.0
        }
        if (candidate.optString("artist_name").lowercase(Locale.ROOT)
            .contains(track.artist.lowercase(Locale.ROOT))) score += 40.0
        val length = candidate.optLong("track_length")
        if (length > 0) {
            val diff = kotlin.math.abs(length - seconds)
            score += when {
                diff <= 2 -> 30.0
                diff <= 5 -> 15.0
                diff <= 10 -> 5.0
                else -> -20.0
            }
        }
        if (score > bestScore) { bestScore = score; best = candidate }
    }
    val chosen = best ?: error("No Musixmatch match")
    val trackId = chosen.optLong("track_id")
    if (chosen.optInt("has_richsync", 0) != 0) {
        val rich = mxmApiGet { token ->
            "$MXM_BASE/track.richsync.get".toUri().buildUpon()
                .appendQueryParameter("app_id", MXM_APP_ID)
                .appendQueryParameter("format", "json")
                .appendQueryParameter("track_id", trackId.toString())
                .appendQueryParameter("usertoken", token)
                .build().toString()
        }?.let { body ->
            JSONObject(body).optJSONObject("message")?.optJSONObject("body")
                ?.optJSONObject("richsync")?.optString("richsync_body")
        }?.let(::mxmRichSyncToLrc)?.takeIf { it.contains('<') }
        if (!rich.isNullOrBlank()) return rich
    }
    if (chosen.optInt("has_subtitles", 0) == 0) error("No Musixmatch lyrics")
    val subtitleBody = mxmApiGet { token ->
        "$MXM_BASE/track.subtitle.get".toUri().buildUpon()
            .appendQueryParameter("app_id", MXM_APP_ID)
            .appendQueryParameter("format", "json")
            .appendQueryParameter("track_id", trackId.toString())
            .appendQueryParameter("subtitle_format", "mxm")
            .appendQueryParameter("usertoken", token)
            .build().toString()
    }?.let { body ->
        JSONObject(body).optJSONObject("message")?.optJSONObject("body")
            ?.optJSONObject("subtitle")?.optString("subtitle_body")
    } ?: error("No Musixmatch lyrics")
    return mxmSubtitleToLrc(subtitleBody)
}

// ---- YouTube Music tab lyrics and timed captions, for ytm:// tracks ----

private var ytClientVersion: String? = null

private fun ytVersion(): String {
    ytClientVersion?.let { return it }
    val fetched = try {
        Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")
            .find(get("https://music.youtube.com/"))?.groupValues?.get(1)
    } catch (_: Exception) { null }
    return (fetched ?: "1.20250101.01.00").also { ytClientVersion = it }
}

private fun ytPost(endpoint: String, extras: JSONObject): JSONObject {
    val version = ytVersion()
    val client = JSONObject()
        .put("clientName", "WEB_REMIX").put("clientVersion", version)
        .put("hl", "en").put("gl", "US")
    val context = JSONObject()
        .put("client", client)
        .put("user", JSONObject().put("lockedSafetyMode", false))
        .put("request", JSONObject().put("useSsl", true))
    val payload = JSONObject().put("context", context)
    extras.keys().forEach { key -> payload.put(key, extras.get(key)) }
    val body = postJson(
        "https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false&hl=en",
        payload.toString(),
        mapOf(
            "X-Origin" to "https://music.youtube.com",
            "Origin" to "https://music.youtube.com",
            "Referer" to "https://music.youtube.com/",
            "X-YouTube-Client-Name" to "67",
            "X-YouTube-Client-Version" to version,
        ),
    )
    return JSONObject(body)
}

private fun ytVideoId(track: Track): String? {
    val fromId = track.id.removePrefix("ytm:").takeIf { Regex("""[A-Za-z0-9_-]{11}""").matches(it) }
    if (fromId != null) return fromId
    val segments = runCatching { track.uri.toUri().pathSegments }.getOrNull().orEmpty()
    return segments.lastOrNull()?.takeIf { Regex("""[A-Za-z0-9_-]{11}""").matches(it) }
}

private fun ytObjectsNamed(root: com.google.gson.JsonElement, name: String): List<com.google.gson.JsonObject> {
    val out = mutableListOf<com.google.gson.JsonObject>()
    fun walk(node: com.google.gson.JsonElement) {
        when {
            node.isJsonObject -> {
                node.asJsonObject.getAsJsonObject(name)?.let(out::add)
                node.asJsonObject.entrySet().forEach { (_, v) -> walk(v) }
            }
            node.isJsonArray -> node.asJsonArray.forEach(::walk)
        }
    }
    walk(root)
    return out
}

private fun ytStrings(element: com.google.gson.JsonElement?): List<String> = when {
    element == null || element.isJsonNull -> emptyList()
    element.isJsonPrimitive -> if (element.asJsonPrimitive.isString) listOf(element.asString) else emptyList()
    element.isJsonArray -> element.asJsonArray.flatMap { ytStrings(it) }
    element.isJsonObject -> {
        val obj = element.asJsonObject
        val direct = obj.get("text")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            ?: obj.get("simpleText")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        direct?.let { listOf(it) } ?: obj.entrySet().flatMap { (_, v) -> ytStrings(v) }
    }
    else -> emptyList()
}

private fun youTubeMusicLyrics(track: Track): String {
    val videoId = ytVideoId(track) ?: error("Not a YouTube Music track")
    val next = ytPost("next", JSONObject()
        .put("videoId", videoId).put("playlistId", "RDAMVM$videoId").put("isAudioOnly", true))
    val nextGson = com.google.gson.JsonParser.parseString(next.toString())
    val tabs = ytObjectsNamed(nextGson, "tabRenderer")
    val endpoint = tabs.firstOrNull { tab -> ytStrings(tab).any { it.equals("Lyrics", ignoreCase = true) } }
        ?.let { ytObjectsNamed(it, "browseEndpoint").firstOrNull() }
        ?: tabs.drop(1).firstNotNullOfOrNull { ytObjectsNamed(it, "browseEndpoint").firstOrNull() }
        ?: error("No Lyrics tab")
    val browseId = endpoint.get("browseId")?.takeIf { it.isJsonPrimitive }?.asString ?: error("No Lyrics tab")
    val extras = JSONObject().put("browseId", browseId)
    endpoint.get("params")?.takeIf { it.isJsonPrimitive }?.asString?.let { extras.put("params", it) }
    val page = ytPost("browse", extras)
    val shelf = ytObjectsNamed(com.google.gson.JsonParser.parseString(page.toString()), "musicDescriptionShelfRenderer")
        .firstOrNull() ?: error("No lyrics on the Lyrics tab")
    return ytStrings(shelf.getAsJsonObject("description")).joinToString("")
        .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}

private fun youTubeTranscriptLyrics(track: Track): String {
    val videoId = ytVideoId(track) ?: error("Not a YouTube Music track")
    val idBytes = videoId.toByteArray(Charsets.UTF_8)
    val proto = byteArrayOf(10, idBytes.size.toByte()) + idBytes
    val params = Base64.getEncoder().encodeToString(proto)
    val response = ytPost("get_transcript", JSONObject().put("params", params))
    val cues = ytObjectsNamed(com.google.gson.JsonParser.parseString(response.toString()), "transcriptCueRenderer")
    return cues.mapNotNull { cue ->
        val start = cue.get("startOffsetMs")?.takeIf { it.isJsonPrimitive }?.asLong ?: return@mapNotNull null
        val text = ytStrings(cue.get("cue")).joinToString("").trim(' ', '\n', '♪')
        text.takeIf { it.isNotBlank() }?.let { timedLine(start, it) }
    }.sorted().joinToString("\n").takeIf { it.isNotBlank() } ?: error("No captions")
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
        LyricsSource.LrcRed -> lrcRedLyrics(track)
        LyricsSource.Bini -> biniLyrics(track)
        LyricsSource.PaxSenix -> paxSenixLyrics(track)
        LyricsSource.Musixmatch -> musixmatchLyrics(track)
        LyricsSource.YouTubeMusic -> youTubeMusicLyrics(track)
        LyricsSource.YouTubeTranscript -> youTubeTranscriptLyrics(track)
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
