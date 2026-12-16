package com.sonora.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the public GitHub repo for a newer SONORA release. No account or
 * sign-in is involved: the latest-release endpoint is public, and updating
 * in place (same signer) preserves all local data and logins.
 */
object UpdateChecker {
    data class Latest(val tag: String, val url: String)

    private const val LATEST_URL =
        "https://api.github.com/repos/kenzojulian111/Sanora-Music-Player/releases/latest"

    /** Numeric dotted-version comparison, tolerant of a leading "v". */
    fun isNewer(latestTag: String, currentVersion: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").trim()
            .split('.')
            .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(latestTag)
        val b = parts(currentVersion)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    suspend fun fetchLatest(): Latest? = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(LATEST_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "SONORA-Android")
            }
            try {
                if (conn.responseCode !in 200..299) return@withContext null
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val tag = json.optString("tag_name")
                val url = json.optString("html_url")
                if (tag.isBlank() || url.isBlank()) null else Latest(tag, url)
            } finally {
                conn.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
