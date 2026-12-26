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
internal data class LyricsResult(val raw: String, val lowConfidence: Boolean = false)

private fun JSONObject.durationMs(): Long? =
    optLong("duration_ms").takeIf { it > 0 } ?: optLong("durationInMillis").takeIf { it > 0 }
        ?: optDouble("duration").takeIf { it.isFinite() && it > 0 }?.let { Math.round(it * 1000) }

private fun JSONObject.textOf(vararg names: String) = names.firstNotNullOfOrNull { nonBlank(it) }.orEmpty()

internal fun lrcRedCandidates(hits: org.json.JSONArray) = hits.objects().mapNotNull { hit ->
    val isrc = hit.optString("isrc").uppercase(Locale.ROOT)
    if (!LRC_RED_ISRC.matches(isrc)) null else LyricsCandidate(
        hit.optString("title"), hit.textOf("artist", "artistName"), hit.textOf("album", "albumName"),
        hit.durationMs(), isrc, synced = true,
    )
}.distinctBy { it.payload }.toList()

internal fun biniCandidates(results: org.json.JSONArray) = results.objects().mapNotNull { hit ->
    val url = hit.nonBlank("lyricsUrl") ?: return@mapNotNull null
    LyricsCandidate(hit.textOf("track_name", "title"), hit.textOf("artist_name", "artist"),
        hit.textOf("album_name", "album"), hit.durationMs(), url, synced = true)
}.distinctBy { it.payload }.toList()

/** Reject unverified responses before persisting them, including late enhanced-LRC word cues. */
internal fun checkedRemoteLyrics(raw: String, durationMs: Long, strongArtistMatch: Boolean): LyricsResult {
    val text = raw.trim()
    require(text.isNotBlank() && text != "null" && text.length <= 1_048_576)
    val lastCue = LrcParser.parse(text).maxOfOrNull { it.marks.lastOrNull()?.timeMs ?: it.timeMs }
    require(lastCue == null || isLyricsCueSanityValid(lastCue, durationMs, strongArtistMatch)) { "Lyrics timing mismatch" }
    return LyricsResult(text, lowConfidence = !strongArtistMatch)
}

/** Album-aware catalogues try album then artist. Single-field searches still score the returned album. */
internal fun <T> LyricsLookup.searchCatalog(
    includeAlbum: Boolean = false,
    search: (LyricsQuery) -> List<LyricsCandidate<T>>,
    download: (T) -> String,
): LyricsResult {
    var fallback: LyricsMatch<T>? = null
    for (query in queries(includeAlbum)) {
        val match = bestMatch(search(query)) ?: continue
        if (match.evaluation.artistMatched) {
            return checkedRemoteLyrics(download(match.candidate.payload), durationMs, true)
        }
        // Do not let an unrelated result shortcut a more specific query for a cover.
        if (query.album.isNotBlank()) continue // check the unfiltered field before trusting a weak lead
        if (fallback == null || match.evaluation.score > fallback.evaluation.score) fallback = match
        if (!extractedOriginalArtist.isNullOrBlank() &&
            normalizeLyricsKey(match.candidate.artist) == normalizeLyricsKey(extractedOriginalArtist)) break
    }
    val match = fallback ?: error("Lyrics not found")
    return checkedRemoteLyrics(download(match.candidate.payload), durationMs, false)
}

private fun lrcRedLyrics(lookup: LyricsLookup) = lookup.searchCatalog(search = { query ->
    val hits = JSONObject(get("https://lrc.red/search.json", "q" to query.terms)).optJSONArray("hits")
    hits?.let(::lrcRedCandidates).orEmpty()
}) { isrc -> betterLyrics(get("https://lrc.red/s/$isrc.ttml")) }

private fun biniLyrics(lookup: LyricsLookup) = lookup.searchCatalog(search = { query ->
    val hits = JSONObject(get("https://lyrics-api.binimum.org/", "track" to query.terms)).optJSONArray("results")
    hits?.let(::biniCandidates).orEmpty()
}) { url -> betterLyrics(get(url)) }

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

private fun paxSenixLyrics(lookup: LyricsLookup): LyricsResult {
    val token = appleToken() ?: error("Apple token unavailable")
    return lookup.searchCatalog(search = { query ->
        val response = JSONObject(get(
            "https://amp-api.music.apple.com/v1/catalog/us/search", "term" to query.terms,
            "types" to "songs", "limit" to "10", "l" to "en-US",
            headers = mapOf("Authorization" to "Bearer $token"),
        ))
        response.optJSONObject("results")?.optJSONObject("songs")?.optJSONArray("data")?.objects()?.mapNotNull { row ->
            val attrs = row.optJSONObject("attributes") ?: return@mapNotNull null
            val id = row.nonBlank("id") ?: return@mapNotNull null
            LyricsCandidate(attrs.optString("name"), attrs.optString("artistName"), attrs.optString("albumName"),
                attrs.durationMs(), id, synced = true)
        }?.toList().orEmpty()
    }) { id ->
        val raw = get("https://lyrics.paxsenix.org/apple-music/lyrics", "id" to id, "ttml" to "true")
        appleTimedLyrics(raw) ?: betterLyrics(raw)
    }
}

// ---- Musixmatch: signed web API, rich-sync preferred over line subtitles ----

private const val MXM_BASE = "https://apic.musixmatch.com/ws/1.1"
private const val MXM_APP_ID = "mobile-app-v1.0"
// Fallback for the shared signing constant used by Musixmatch's public web client.
// The bundle lookup below takes precedence. Rotation can invalidate this fallback.
// Never log this value, signed URLs or the separate runtime token.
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

private fun musixmatchLyrics(lookup: LyricsLookup) = lookup.searchCatalog(search = { query ->
    val searchBody = mxmApiGet { token ->
        "$MXM_BASE/track.search".toUri().buildUpon()
            .appendQueryParameter("app_id", MXM_APP_ID)
            .appendQueryParameter("format", "json")
            .appendQueryParameter("q_track", query.title)
            .apply { if (query.artist.isNotBlank()) appendQueryParameter("q_artist", query.artist) }
            .appendQueryParameter("f_has_lyrics", "1")
            .appendQueryParameter("s_track_rating", "desc")
            .appendQueryParameter("quorum_factor", "1")
            .appendQueryParameter("page_size", "10")
            .appendQueryParameter("page", "1")
            .appendQueryParameter("usertoken", token)
            .build().toString()
    } ?: error("Musixmatch search unavailable")
    JSONObject(searchBody).optJSONObject("message")?.optJSONObject("body")?.optJSONArray("track_list")
        ?.objects()?.mapNotNull { row ->
            val candidate = row.optJSONObject("track") ?: return@mapNotNull null
            if (candidate.optLong("track_id") <= 0) return@mapNotNull null
            LyricsCandidate(candidate.optString("track_name"), candidate.optString("artist_name"),
                candidate.optString("album_name"), candidate.optLong("track_length") * 1000, candidate,
                synced = candidate.optInt("has_richsync") != 0 || candidate.optInt("has_subtitles") != 0)
        }?.toList().orEmpty()
}, download = ::musixmatchDownload)

private fun musixmatchDownload(chosen: JSONObject): String {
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

private fun org.json.JSONArray.objects() = (0 until length()).asSequence().mapNotNull { optJSONObject(it) }

private fun JSONObject.nonBlank(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() }

internal data class ManualLyricCandidate(
    val title: String, val artist: String, val album: String, val durationMs: Long, val raw: String, val id: String,
)

/** Manual picks are deliberately not filtered by artist, title or timing. */
internal fun manualLyricCandidates(results: org.json.JSONArray): List<ManualLyricCandidate> =
    results.objects().mapNotNull { row ->
        if (row.optBoolean("instrumental")) return@mapNotNull null
        val raw = row.nonBlank("syncedLyrics") ?: row.nonBlank("plainLyrics") ?: return@mapNotNull null
        ManualLyricCandidate(row.textOf("trackName", "name"), row.textOf("artistName"), row.textOf("albumName"),
            row.durationMs() ?: 0L, raw, row.optString("id"))
    }.toList()

private fun lrclib(query: LyricsQuery): List<ManualLyricCandidate> {
    require(query.title.isNotBlank())
    val fields = buildList {
        add("track_name" to query.title)
        if (query.artist.isNotBlank()) add("artist_name" to query.artist)
        if (query.album.isNotBlank()) add("album_name" to query.album)
    }
    return manualLyricCandidates(org.json.JSONArray(get("https://lrclib.net/api/search", *fields.toTypedArray())))
}

internal fun searchManualLyrics(title: String, artist: String): List<ManualLyricCandidate> =
    lrclib(LyricsQuery(title.trim(), artist.trim(), ""))

internal fun lrclibCandidates(rows: List<ManualLyricCandidate>) = rows.map {
    LyricsCandidate(it.title, it.artist, it.album, it.durationMs, it.raw, synced = it.raw.trimStart().startsWith('['))
}

private fun lrclibLyrics(lookup: LyricsLookup) = lookup.searchCatalog(
    includeAlbum = true, search = { lrclibCandidates(lrclib(it)) }, download = { it },
)

private fun lyricsBody(raw: String): String {
    val lines = LrcParser.parse(raw)
    return normalizeLyricsKey(if (lines.isEmpty()) raw else lines.joinToString(" ") { it.text })
}

// Some single-result providers send bare TTML. A query is not evidence of a match:
// only accept untagged lyrics if the text agrees with an independently matched recording.
private fun singleDocument(source: LyricsSource, lookup: LyricsLookup): LyricsResult {
    val query = lookup.queries(includeAlbum = false).firstOrNull() ?: error("Missing track metadata")
    val seconds = (lookup.durationMs / 1000).toString()
    val response = if (source == LyricsSource.Plus) {
        get("https://lyricsplus.prjktla.my.id/v2/lyrics/get", "title" to query.title,
            "artist" to query.artist, "album" to lookup.album, "duration" to seconds)
    } else {
        val path = if (source == LyricsSource.Portato) "qq/getLyrics" else "getLyrics"
        get("https://lyrics-api.boidu.dev/$path", "s" to query.title, "a" to query.artist, "d" to seconds)
    }
    val json = if (response.trimStart().startsWith('{')) JSONObject(response) else null
    val raw = if (source == LyricsSource.Plus) {
        val rows = requireNotNull(json).getJSONArray("lyrics")
        (0 until rows.length()).joinToString("\n") { plusLine(rows.getJSONObject(it)) }
    } else betterLyrics(response)
    val meta = json?.optJSONObject("metadata") ?: json?.optJSONObject("track") ?: json
    val title = meta?.textOf("title", "trackName", "track_name", "name").orEmpty()
    val artist = meta?.textOf("artist", "artistName", "artist_name").orEmpty()
    val duration = meta?.durationMs()
    val strong = if (title.isNotBlank() && artist.isNotBlank() && duration != null) {
        val verdict = evaluateLyricsCandidate(title, artist, duration, lookup)
        require(verdict.accepted && (verdict.artistMatched || lookup.isCover))
        verdict.artistMatched
    } else {
        val verified = lrclibLyrics(lookup)
        val text = lyricsBody(raw)
        require(text.isNotEmpty() && text == lyricsBody(verified.raw))
        !verified.lowConfidence
    }
    return checkedRemoteLyrics(raw, lookup.durationMs, strong)
}

internal fun fetchLyrics(track: Track, source: LyricsSource, lookup: LyricsLookup): String =
    fetchLyricsMatch(track, source, lookup).raw

internal fun fetchLyricsMatch(track: Track, source: LyricsSource, lookup: LyricsLookup): LyricsResult = when (source) {
    LyricsSource.Local -> LyricsResult(track.lyrics.orEmpty().trim().also { require(it.isNotBlank() && it.length <= 1_048_576) })
    // YouTube lyrics and captions are already tied to this video ID, not a title search.
    LyricsSource.YouTubeMusic -> checkedRemoteLyrics(youTubeMusicLyrics(track), lookup.durationMs, true)
    LyricsSource.YouTubeTranscript -> checkedRemoteLyrics(youTubeTranscriptLyrics(track), lookup.durationMs, true)
    LyricsSource.Unison -> error("Only saved Unison lyrics are available.")
    LyricsSource.Lrclib -> lrclibLyrics(lookup)
    LyricsSource.Plus, LyricsSource.Better, LyricsSource.Portato -> singleDocument(source, lookup)
    LyricsSource.Kugou -> lookup.searchCatalog(search = { query ->
        JSONObject(get("https://lyrics.kugou.com/search", "ver" to "1", "man" to "yes", "client" to "pc",
            "keyword" to query.terms)).getJSONArray("candidates").objects().map { hit ->
            LyricsCandidate(hit.optString("song"), hit.textOf("singer", "artist"), hit.textOf("album"),
                hit.optLong("duration"), hit, synced = true)
        }.toList()
    }) { hit ->
        val data = JSONObject(get("https://lyrics.kugou.com/download", "fmt" to "lrc", "charset" to "utf8",
            "client" to "pc", "ver" to "1", "id" to hit.getString("id"), "accesskey" to hit.getString("accesskey")))
        Base64.getMimeDecoder().decode(data.getString("content")).decodeToString()
    }
    LyricsSource.LrcRed -> lrcRedLyrics(lookup)
    LyricsSource.Bini -> biniLyrics(lookup)
    LyricsSource.PaxSenix -> paxSenixLyrics(lookup)
    LyricsSource.Musixmatch -> musixmatchLyrics(lookup)
    LyricsSource.Genius -> lookup.searchCatalog(search = { query ->
        val sections = JSONObject(get("https://genius.com/api/search/multi", "q" to query.terms))
            .getJSONObject("response").getJSONArray("sections")
        val songs = sections.objects().first { it.optString("type") == "song" }
        songs.getJSONArray("hits").objects().mapNotNull { it.optJSONObject("result") }.mapNotNull { hit ->
            val path = hit.nonBlank("path") ?: return@mapNotNull null
            LyricsCandidate(hit.optString("title"), hit.optJSONObject("primary_artist")?.optString("name").orEmpty(),
                hit.optJSONObject("album")?.optString("name").orEmpty(), hit.durationMs(), path)
        }.toList()
    }) { path ->
        require(path.startsWith('/'))
        val page = get("https://genius.com$path")
        Regex("""<div[^>]*data-lyrics-container="true"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(page).joinToString("\n") { Html.fromHtml(it.groupValues[1], Html.FROM_HTML_MODE_COMPACT).toString() }
    }
}
