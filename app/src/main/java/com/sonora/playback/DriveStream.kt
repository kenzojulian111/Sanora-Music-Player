package com.sonora.playback

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** What a shared Drive audio file says about itself, read from its stream. */
data class DriveMetadata(
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val artwork: Uri?,
)

/**
 * Resolves a shared Drive file id into a URL that really serves the audio.
 *
 * Drive answers some downloads with an HTML "can't scan for viruses"
 * confirmation page instead of the media. That page's form is followed here,
 * the answer is checked once, and the result is cached so playback and seek do
 * not pay for it again.
 */
object DriveStream {
    internal data class Resolved(val url: String, val isFlac: Boolean)
    private const val TTL_MS = 20 * 60 * 1000L
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
    private val cache = ConcurrentHashMap<String, Pair<Long, Resolved>>()

    suspend fun resolve(id: String): String = resolveAudio(id).url

    internal suspend fun resolveAudio(id: String): Resolved = withContext(Dispatchers.IO) {
        cache[id]?.takeIf { it.first > System.currentTimeMillis() }?.let { return@withContext it.second }
        val resolved = checkAudioUrl(DriveLink.downloadUrl(id))
        cache[id] = System.currentTimeMillis() + TTL_MS to resolved
        resolved
    }

    /** The player reported [id]'s URL dead: the next play resolves again. */
    fun forget(id: String) {
        cache.remove(id)
    }

    /**
     * Reads title/artist/album/duration and the embedded cover of [id]'s audio
     * stream. The cover is written once to the cache dir and returned as a
     * file URI, so the artwork loader can pick it up like any other cover.
     */
    suspend fun metadata(context: Context, id: String): DriveMetadata = withContext(Dispatchers.IO) {
        val url = resolve(id)
        val artDir = File(context.cacheDir, "drive-art").apply { mkdirs() }
        val artFile = File(artDir, id)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(url, mapOf("User-Agent" to USER_AGENT))
            val picture = retriever.embeddedPicture
            val artwork = if (picture != null) {
                if (!artFile.isFile || artFile.length() == 0L) artFile.writeBytes(picture)
                Uri.fromFile(artFile)
            } else {
                null
            }
            DriveMetadata(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                artwork = artwork,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    internal fun checkAudioUrl(direct: String): Resolved {
        val first = peek(direct)
        if (first.code !in 200..299) throw IOException("Google Drive answered HTTP ${first.code}")
        if (!first.isHtml) return Resolved(direct, first.isFlac)
        val retry = formAction(first.body) ?: throw IOException(
            "Google Drive returned a web page instead of audio. Share the file as anyone with the link.",
        )
        val second = peek(retry)
        if (second.code !in 200..299) throw IOException("Google Drive answered HTTP ${second.code}")
        if (!second.isHtml) return Resolved(retry, second.isFlac)
        throw IOException(
            "Google Drive did not return the audio. Check that the file is public and its download quota is not exceeded.",
        )
    }

    private class Peek(val code: Int, val isHtml: Boolean, val body: String, val isFlac: Boolean)

    private fun peek(url: String): Peek {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Range", "bytes=0-3")
            setRequestProperty("Accept-Encoding", "identity")
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            useCaches = false
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) return Peek(code, false, "", false)
            val type = conn.contentType.orEmpty()
            return conn.inputStream.use { input ->
                val prefix = ByteArray(4)
                var count = 0
                while (count < prefix.size) {
                    val read = input.read(prefix, count, prefix.size - count)
                    if (read <= 0) break
                    count += read
                }
                val text = String(prefix, 0, count, Charsets.UTF_8)
                val isHtml = type.contains("html", ignoreCase = true) || text.trimStart().startsWith("<")
                // Even a server ignoring Range can only contribute four audio
                // bytes here. Confirmation HTML has a separate bounded cap.
                val body = if (isHtml) text + input.readCappedUtf8(256 * 1024 - count) else ""
                Peek(code, isHtml, body, count == 4 && text == "fLaC")
            }
        } finally {
            conn.disconnect()
        }
    }

    private val FORM = Regex(
        """<form[^>]*action="([^"]+)"[^>]*>(.*?)</form>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val INPUT_TAG = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)

    /**
     * The confirmation page's form as a GET URL, or null when the page has no
     * usable form. Kept internal so it can be tested without the network.
     */
    internal fun formAction(html: String): String? {
        val form = FORM.find(html) ?: return null
        val action = form.groupValues[1].replace("&amp;", "&")
        val fields = LinkedHashMap<String, String>()
        INPUT_TAG.findAll(form.groupValues[2]).forEach { tag ->
            val name = attr(tag.value, "name") ?: return@forEach
            fields[name] = attr(tag.value, "value").orEmpty().replace("&amp;", "&")
        }
        if (fields.isEmpty()) return null
        val query = fields.entries.joinToString("&") { (key, value) ->
            URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
        }
        return action + (if ('?' in action) "&" else "?") + query
    }

    private fun attr(tag: String, name: String): String? =
        Regex("""\b$name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
            .find(tag)?.groupValues?.get(1)
}
