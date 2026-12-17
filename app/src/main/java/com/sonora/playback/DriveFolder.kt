package com.sonora.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** One audio file inside a shared Google Drive folder. */
data class DriveFile(val id: String, val name: String)

/**
 * Best-effort listing of a public ("anyone with the link") Drive folder.
 *
 * No API key or OAuth is involved, so the listing is scraped from the folder
 * pages: the legacy embedded list view, the `_DRIVE_ivd` data blob of the
 * modern page, and finally plain `"<id>","<name>.<ext>"` pairs. The result is
 * cached briefly so typing in the search box does not refetch it.
 */
object DriveFolder {
    private val AUDIO_EXT = Regex("""\.(mp3|flac|m4a|ogg|opus|wav|aac)$""", RegexOption.IGNORE_CASE)
    private val ID = Regex("[A-Za-z0-9_-]{10,}")
    private val ENTRY = Regex(
        "\"([A-Za-z0-9_-]{20,})\",\"([^\"]+\\.(?:mp3|flac|m4a|ogg|opus|wav|aac))\"",
        RegexOption.IGNORE_CASE,
    )
    private val EMBEDDED_ENTRY = Regex(
        """id="entry-([A-Za-z0-9_-]{10,})".*?flip-entry-title[^>]*>([^<]+)<""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val IVD = Regex("""window\['_DRIVE_ivd'\]\s*=\s*'((?:[^'\\]|\\.)*)'""", RegexOption.DOT_MATCHES_ALL)

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
    private const val MAX_PAGE_BYTES = 4 * 1024 * 1024
    private const val CACHE_TTL_MS = 5 * 60 * 1000L
    private val cache = ConcurrentHashMap<String, Pair<Long, List<DriveFile>>>()

    /** Everything [parse] can recognise, deduplicated by file id and name-sorted. */
    fun parse(html: String): List<DriveFile> {
        val byId = LinkedHashMap<String, DriveFile>()
        fun add(id: String, rawName: String) {
            val name = unescape(rawName).trim()
            if (!ID.matches(id) || name.isBlank() || !AUDIO_EXT.containsMatchIn(name)) return
            byId.putIfAbsent(id, DriveFile(id, name))
        }
        EMBEDDED_ENTRY.findAll(html).forEach { add(it.groupValues[1], it.groupValues[2]) }
        IVD.find(html)?.let { match -> parseIvd(match.groupValues[1]).forEach { add(it.id, it.name) } }
        ENTRY.findAll(html).forEach { add(it.groupValues[1], it.groupValues[2]) }
        return byId.values.sortedBy { it.name.lowercase() }
    }

    suspend fun list(folderId: String): List<DriveFile> = withContext(Dispatchers.IO) {
        cache[folderId]?.takeIf { it.first > System.currentTimeMillis() }?.let { return@withContext it.second }
        val embedded = runCatching {
            get("https://drive.google.com/embeddedfolderview?id=$folderId#list")
        }.getOrDefault("")
        val page = if (parse(embedded).isEmpty()) {
            get("https://drive.google.com/drive/folders/$folderId")
        } else {
            embedded
        }
        val files = parse(page)
        if (files.isEmpty() && !page.contains("_DRIVE_ivd") && !page.contains("flip-entry")) {
            throw IOException("This folder is empty or not shared as anyone with the link")
        }
        cache[folderId] = System.currentTimeMillis() + CACHE_TTL_MS to files
        files
    }

    /**
     * The modern folder page ships its file table as a JS-escaped JSON array
     * (`window['_DRIVE_ivd']`): nested arrays where a file entry is
     * `[id, [parents], name, mime, ...]`. Walking for that shape survives
     * Google reordering the surrounding metadata.
     */
    private fun parseIvd(raw: String): List<DriveFile> {
        val text = unescape(raw).trim()
        val root: Any = runCatching { JSONArray(text) }.getOrNull()
            ?: runCatching { JSONObject(text) }.getOrNull()
            ?: return emptyList()
        val out = mutableListOf<DriveFile>()
        fun walk(node: Any?) {
            when (node) {
                is JSONArray -> {
                    val id = node.opt(0) as? String
                    val name = node.opt(2) as? String
                    val mime = node.opt(3) as? String
                    if (id != null && name != null &&
                        (AUDIO_EXT.containsMatchIn(name) || mime?.startsWith("audio/") == true)
                    ) out += DriveFile(id, unescape(name))
                    for (i in 0 until node.length()) walk(node.opt(i))
                }
                is JSONObject -> node.keys().forEach { walk(node.opt(it)) }
            }
        }
        walk(root)
        return out
    }

    private fun get(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", USER_AGENT)
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            useCaches = false
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream ?: return ""
            return stream.use { it.readCappedUtf8(MAX_PAGE_BYTES) }
        } finally {
            conn.disconnect()
        }
    }

    /** Turns JS string escapes (`\xHH`, `\uHHHH`, `\"`, ...) and HTML entities into text. */
    private fun unescape(value: String): String = value
        .replace(Regex("""\\x([0-9a-fA-F]{2})""")) { it.groupValues[1].toInt(16).toChar().toString() }
        .replace(Regex("""\\u([0-9a-fA-F]{4})""")) { it.groupValues[1].toInt(16).toChar().toString() }
        .replace("\\/", "/").replace("\\\"", "\"").replace("\\'", "'").replace("\\\\", "\\")
        .replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
}

/** Bounded read: scraped pages are untrusted, so never buffer without a cap. */
internal fun InputStream.readCappedUtf8(max: Int): String {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < max) {
        val read = read(buffer)
        if (read < 0) break
        out.write(buffer, 0, minOf(read, max - out.size()))
    }
    return out.toString("UTF-8")
}
