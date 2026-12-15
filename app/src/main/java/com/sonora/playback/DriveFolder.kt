package com.sonora.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** One audio file inside a shared Google Drive folder. */
data class DriveFile(val id: String, val name: String)

/**
 * Best-effort listing of a public ("anyone with the link") Drive folder by
 * scraping the folder page's embedded data — there is no API key here, so
 * this finds the `"<id>","<name>.<audio ext>"` pairs the page ships.
 */
object DriveFolder {
    private val ENTRY = Regex(
        "\"([A-Za-z0-9_-]{20,})\",\"([^\"]+\\.(?:mp3|flac|m4a|ogg|opus|wav|aac))\"",
        RegexOption.IGNORE_CASE,
    )

    fun parse(html: String): List<DriveFile> {
        val byId = LinkedHashMap<String, DriveFile>()
        for (match in ENTRY.findAll(html)) {
            val id = match.groupValues[1]
            val name = match.groupValues[2]
                .replace("\\u0026", "&")
                .replace("\\\"", "\"")
                .trim()
            if (name.isNotBlank()) byId.putIfAbsent(id, DriveFile(id, name))
        }
        return byId.values.sortedBy { it.name.lowercase() }
    }

    suspend fun list(folderId: String): List<DriveFile> = withContext(Dispatchers.IO) {
        val conn = (URL("https://drive.google.com/drive/folders/$folderId").openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36")
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
        }
        try {
            val html = try {
                conn.inputStream.bufferedReader().readText()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                conn.errorStream?.bufferedReader()?.readText().orEmpty()
            }
            parse(html)
        } finally {
            conn.disconnect()
        }
    }
}
