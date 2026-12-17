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
    private const val BLOCKED = "PLAYLIST_FETCH_BLOCKED: Spotify track list unavailable. Check playlist visibility and connection."

    suspend fun fetch(url: String): Pair<ImportedPlaylistEntity, List<ImportedPlaylistTrackEntity>> =
        withContext(Dispatchers.IO) { parse(url, ::get) }

    internal fun parse(url: String, load: (String) -> String): Pair<ImportedPlaylistEntity, List<ImportedPlaylistTrackEntity>> {
        val id = requireNotNull(playlist.matchEntire(url.trim())) { "Enter a public Spotify playlist URL." }.groupValues[1]
        val source = "https://open.spotify.com/playlist/$id"
        val entity = try {
            val html = load("https://open.spotify.com/embed/playlist/$id")
            val json = script.find(html)?.groupValues?.get(1).orEmpty()
            JSONObject(json).getJSONObject("props").getJSONObject("pageProps")
                .getJSONObject("state").getJSONObject("data").getJSONObject("entity")
        } catch (e: JSONException) {
            throw IOException(BLOCKED, e)
        } catch (e: IOException) {
            throw IOException(BLOCKED, e)
        }
        val list = entity.optJSONArray("trackList") ?: throw IOException(BLOCKED)
        val tracks = (0 until list.length()).mapNotNull { index ->
            val row = list.optJSONObject(index) ?: return@mapNotNull null
            val title = row.string("title") ?: return@mapNotNull null
            val artist = row.string("subtitle").orEmpty().replace('\u00a0', ' ')
            ImportedPlaylistTrackEntity(
                playlistId = id, positionIndex = index, title = title, artist = artist,
                album = row.string("album"), durationMs = row.optLong("duration", 0L),
                artworkUrl = row.cover(), normalizedKey = key(title, artist)
            )
        }
        if (tracks.isEmpty() && list.length() > 0) throw IOException(BLOCKED)
        val name = entity.string("name") ?: entity.string("title")
        val cover = entity.cover()
        val fallback = if (name == null || cover == null) {
            try { metadata(load(source)) } catch (_: IOException) { emptyMap() }
        } else emptyMap()
        return ImportedPlaylistEntity(
            playlistId = id, sourceUrl = source, title = name ?: fallback["og:title"] ?: "Spotify playlist",
            coverUrl = cover ?: fallback["og:image"], trackCount = tracks.size,
            importedAtEpochMs = System.currentTimeMillis()
        ) to tracks
    }

    private fun JSONObject.string(field: String) = (opt(field) as? String)?.trim()?.takeIf { it.isNotEmpty() }

    private fun JSONObject.cover(): String? {
        val sources = optJSONObject("coverArt")?.optJSONArray("sources") ?: return null
        return (0 until sources.length()).mapNotNull { sources.optJSONObject(it) }
            .filter { it.string("url") != null }.maxByOrNull { it.optInt("width") }?.string("url")
    }

    private val tags = Regex("""(?i)<meta\s+[^>]+>""")
    private val attributes = Regex("""(?i)(property|content)\s*=\s*(["'])(.*?)\2""")
    private fun metadata(html: String) = tags.findAll(html).mapNotNull { tag ->
        val values = attributes.findAll(tag.value).associate { it.groupValues[1].lowercase() to it.groupValues[3] }
        val property = values["property"] ?: return@mapNotNull null
        val content = values["content"] ?: return@mapNotNull null
        property to content.replace("&#39;", "'").replace("&quot;", "\"").replace("&amp;", "&")
    }.toMap()

    private val marks = Regex("""\p{M}+""")
    private fun key(title: String, artist: String): String {
        val primary = artist.substringBefore(',').trim()
        return Normalizer.normalize("$title|$primary".lowercase(), Normalizer.Form.NFD).replace(marks, "")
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
