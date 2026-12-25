package com.sonora.data

import com.sonora.playback.readCappedUtf8
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.abs

object SpotifyPublicPlaylistParser {
    private val playlist = Regex("""https://open\.spotify\.com/(?:intl-[\w-]+/)?(?:embed/)?playlist/([A-Za-z0-9]{22})/?(?:[?#].*)?""")
    private val script = Regex("""(?is)<script\b[^>]*\bid\s*=\s*["']__NEXT_DATA__["'][^>]*>(.*?)</script>""")
    internal const val PRIVATE = "This playlist is private or unavailable. Make it public in Spotify and try again."
    private const val BLOCKED = "PLAYLIST_FETCH_BLOCKED: Spotify blocked track reading or playlist layout changed"
    private val http by lazy {
        com.sonora.qobuz.transport.newBuilder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS).readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()
    }
    data class Preview(val playlist: ImportedPlaylistEntity, val tracks: List<ImportedPlaylistTrackEntity>, val notice: String?)

    /** Pure validation: short links are validated here and resolved separately by the network layer. */
    fun normalize(input: String): String {
        val value = input.trim()
        if (value.startsWith("spotify:")) {
            val id = Regex("spotify:playlist:([A-Za-z0-9]{22})").matchEntire(value)?.groupValues?.get(1)
                ?: throw IllegalArgumentException("Enter a Spotify playlist URI (spotify:playlist:ID), not a track or album.")
            return "https://open.spotify.com/playlist/$id"
        }
        val uri = runCatching { java.net.URI(value) }.getOrNull()
            ?: throw IllegalArgumentException("Enter a valid Spotify playlist link.")
        require(uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443)) { "Enter an https Spotify playlist link." }
        if (uri.host == "spotify.link") {
            require(Regex("/[A-Za-z0-9_-]{1,200}/?").matches(uri.path.orEmpty())) { "Malformed Spotify short link." }
            return value
        }
        require(uri.host == "open.spotify.com") { "Enter a link from open.spotify.com or spotify.link." }
        require(!Regex("/(?:intl-[^/]+/)?(?:track|album)/").containsMatchIn(uri.path)) { "This is a track or album link. Paste a playlist link instead." }
        val id = playlist.matchEntire(value)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("Enter a valid Spotify playlist link.")
        return "https://open.spotify.com/playlist/$id"
    }

    suspend fun fetch(url: String): Pair<ImportedPlaylistEntity, List<ImportedPlaylistTrackEntity>> =
        fetchPreview(url).let { it.playlist to it.tracks }

    suspend fun fetchPreview(input: String): Preview = fetchPreview(input, ::request)

    internal suspend fun fetchPreview(input: String, load: suspend (String) -> Reply): Preview {
        var normalized = normalize(input)
        if (java.net.URI(normalized).host == "spotify.link") {
            var target = normalized
            var resolved: String? = null
            for (step in 0 until 6) {
                val reply = load(target)
                if (reply.code in 300..399) {
                    val location = reply.location ?: throw IOException("Spotify short link has no destination.")
                    val next = java.net.URI(target).resolve(location)
                    require(next.scheme == "https" && next.rawUserInfo == null && next.port in listOf(-1, 443) &&
                        next.host in listOf("spotify.link", "open.spotify.com", "spotify.app.link")) { "Spotify short link redirected to an unsupported address." }
                    target = next.toString()
                    if (next.host == "open.spotify.com") { resolved = normalize(target); break }
                } else throw IOException("This Spotify short link is unavailable. Try the full playlist link.")
            }
            normalized = resolved ?: throw IOException("Too many Spotify redirects. Use the full playlist link.")
        }
        val id = normalized.substringAfterLast('/')
        val embed = load("https://open.spotify.com/embed/playlist/$id")
        if (embed.code == 403 || embed.code == 404) throw IOException(PRIVATE)
        if (embed.code !in 200..299) throw IOException("Spotify could not read this playlist (HTTP " + embed.code + "). Try again later.")
        // oEmbed only supplies title/thumbnail; it can never replace the track list.
        var fallback = ""
        val data = script.find(embed.body)?.groupValues?.get(1)
        val entity = runCatching { JSONObject(data.orEmpty()).getJSONObject("props").getJSONObject("pageProps")
            .getJSONObject("state").getJSONObject("data").getJSONObject("entity") }.getOrNull()
        if (entity == null || entity.string("name") == null || entity.cover() == null) {
            fallback = try { load(oembed(normalized)).body }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { "" }
        }
        val result = parse(normalized) { if (it.contains("/embed/")) embed.body else fallback }
        val count = result.second.size
        val truncated = count >= 100 || (entity?.optInt("totalCount", 0) ?: 0) > count ||
            (entity?.optInt("trackCount", 0) ?: 0) > count || (entity?.optInt("totalTrackCount", 0) ?: 0) > count ||
            entity?.optBoolean("isTruncated") == true || entity?.optBoolean("hasMore") == true
        return Preview(result.first, result.second, if (truncated)
            "Spotify public preview returned the first $count tracks (private or larger playlists may be limited)." else null)
    }

    private fun oembed(url: String) = "https://open.spotify.com/oembed?url=" + URLEncoder.encode(url, "UTF-8")

    internal fun parse(url: String, load: (String) -> String): Pair<ImportedPlaylistEntity, List<ImportedPlaylistTrackEntity>> {
        val source = normalize(url)
        require(!source.startsWith("https://spotify.link")) { "Resolve the short link before reading its playlist." }
        val id = source.substringAfterLast('/')
        val entity = try {
            val html = load("https://open.spotify.com/embed/playlist/$id")
            val json = script.find(html)?.groupValues?.get(1).orEmpty()
            JSONObject(json).getJSONObject("props").getJSONObject("pageProps")
                .getJSONObject("state").getJSONObject("data").getJSONObject("entity")
        } catch (e: JSONException) {
            val title = runCatching { JSONObject(load(oembed(source))).optString("title") }.getOrNull().orEmpty()
            throw IOException(BLOCKED + if (title.isBlank()) "" else " ($title)", e)
        }
        val list = entity.optJSONArray("trackList") ?: throw IOException(PRIVATE)
        val tracks = (0 until list.length()).mapNotNull { index ->
            val row = list.optJSONObject(index) ?: throw IOException(BLOCKED)
            val title = row.string("title") ?: throw IOException(BLOCKED)
            val artists = row.optJSONArray("artists")?.let { array ->
                (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.string("name") ?: (array.opt(i) as? String) }
                    .joinToString(", ")
            }
            val artist = (artists?.takeIf { it.isNotBlank() } ?: row.string("subtitle")).orEmpty().replace('\u00a0', ' ')
            ImportedPlaylistTrackEntity(
                playlistId = id, positionIndex = index, title = title, artist = artist,
                album = row.string("album"), durationMs = row.optLong("durationMs", row.optLong("duration", 0L)).coerceAtLeast(0),
                artworkUrl = row.cover(), normalizedKey = key(title, artist)
            )
        }
        if (tracks.isEmpty()) throw IOException(if (list.length() == 0) PRIVATE else BLOCKED)
        val name = entity.string("name") ?: entity.string("title")
        val cover = entity.cover()
        val fallback = if (name == null || cover == null) {
            runCatching { JSONObject(load(oembed(source))) }.getOrNull()
        } else null
        return ImportedPlaylistEntity(
            playlistId = id, sourceUrl = source, title = name ?: fallback?.string("title") ?: "Spotify playlist",
            coverUrl = cover ?: fallback?.string("thumbnail_url"), trackCount = tracks.size,
            importedAtEpochMs = System.currentTimeMillis()
        ) to tracks
    }

    internal data class Reply(val code: Int, val location: String?, val body: String)
    private suspend fun request(url: String): Reply = kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        val call = http.newCall(okhttp3.Request.Builder().url(url).header("User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                try {
                    val reply = response.use { Reply(it.code, it.header("Location"),
                        it.body?.byteStream()?.use { stream -> stream.readCappedUtf8(4 * 1024 * 1024) }.orEmpty()) }
                    if (continuation.isActive) continuation.resumeWith(Result.success(reply))
                } catch (e: Exception) { if (continuation.isActive) continuation.resumeWith(Result.failure(e)) }
            }
        })
    }

    private fun JSONObject.string(field: String) = (opt(field) as? String)?.trim()?.takeIf { it.isNotEmpty() }

    private fun JSONObject.cover(): String? {
        val sources = optJSONObject("coverArt")?.optJSONArray("sources") ?: return null
        return (0 until sources.length()).mapNotNull { sources.optJSONObject(it) }
            .filter { it.string("url") != null }.maxByOrNull { it.optInt("width") }?.string("url")
    }

    private val marks = Regex("""\p{M}+""")
    private fun key(title: String, artist: String): String {
        val primary = artist.substringBefore(',').trim()
        return Normalizer.normalize("$title|$primary".lowercase(java.util.Locale.ROOT), Normalizer.Form.NFD).replace(marks, "")
    }

    private val musicBrainz = Mutex()
    private var lastRequestNs: Long? = null
    private val isrcPattern = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")

    // Only the opt-in importer calls this. Spotify's embed does not supply ISRCs.
    suspend fun lookupIsrc(track: ImportedPlaylistTrackEntity): String? {
        if (track.artist.isBlank() || track.title.isBlank()) return null
        fun escape(value: String) = value.replace("\\", "\\\\").replace("\"", "\\\"")
        val title = escape(track.title)
        val artist = escape(track.artist.substringBefore(',').trim())
        val query = URLEncoder.encode("recording:\"$title\" AND artist:\"$artist\"", "UTF-8")
        return withContext(Dispatchers.IO) {
            musicBrainz.withLock {
                lastRequestNs?.let { delay(1000L - (System.nanoTime() - it) / 1_000_000L) }
                lastRequestNs = System.nanoTime()
                try {
                    selectIsrc(track, get("https://musicbrainz.org/ws/2/recording?fmt=json&limit=10&query=$query"))
                } catch (_: IOException) {
                    null
                } catch (_: JSONException) {
                    null
                }
            }
        }
    }

    internal fun selectIsrc(track: ImportedPlaylistTrackEntity, json: String): String? {
        val recordings = JSONObject(json).optJSONArray("recordings") ?: return null
        for (i in 0 until recordings.length()) {
            val row = recordings.optJSONObject(i) ?: continue
            val title = row.string("title") ?: continue
            val credit = row.optJSONArray("artist-credit")?.optJSONObject(0) ?: continue
            val artist = credit.string("name") ?: credit.optJSONObject("artist")?.string("name") ?: continue
            if (key(title, artist) != key(track.title, track.artist)) continue
            val length = row.optLong("length", 0L)
            if (length > 0 && track.durationMs > 0 && abs(length - track.durationMs) > 3000) continue
            val codes = row.optJSONArray("isrcs") ?: continue
            for (j in 0 until codes.length()) {
                val code = codes.optString(j).uppercase()
                if (isrcPattern.matches(code)) return code
            }
        }
        return null
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "Sonora/1.0 (Android com.sonora)")
            val code = connection.responseCode
            if (code !in 200..299) throw java.io.IOException("Spotify playlist page answered HTTP $code")
            connection.inputStream.use { it.readCappedUtf8(4 * 1024 * 1024) }
        } finally {
            connection.disconnect()
        }
    }
}
