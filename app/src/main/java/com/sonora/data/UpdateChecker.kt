package com.sonora.data

import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest

internal data class Asset(val name: String, val url: String, val size: Long = 0, val digest: String? = null)
internal data class Release(
    val tag: String, val url: String, val notes: String, val apk: Asset?, val sums: Asset?, val banner: String?,
)

internal object UpdateChecker {
    const val REPO = "kenzojulian111/Sanora-Music-Player"
    const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private val version = Regex("v?(0|[1-9][0-9]*)(?:[.](0|[1-9][0-9]*))?(?:[.](0|[1-9][0-9]*))?(?:-stable)?(?:[+][a-z0-9-]+(?:[.][a-z0-9-]+)*)?", RegexOption.IGNORE_CASE)

    // Historical SONORA tags use -stable. Exclude all other pre-release labels.
    private fun parts(tag: String): List<Long>? {
        if (tag.length > 100) return null
        val match = version.matchEntire(tag.trim()) ?: return null
        return (1..3).map { match.groupValues[it].ifEmpty { "0" }.toLongOrNull() ?: return null }
    }

    fun isNewer(tag: String, installed: String): Boolean {
        val a = parts(tag) ?: return false
        val b = parts(installed) ?: return false
        return a.indices.firstOrNull { a[it] != b[it] }?.let { a[it] > b[it] } ?: false
    }

    private val hosts = setOf("github.com", "raw.githubusercontent.com", "user-images.githubusercontent.com",
        "private-user-images.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")

    fun safeUrl(url: String, redirect: Boolean = false): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) &&
            (uri.host in hosts || (redirect && uri.host == "release-assets.githubusercontent.com"))
    }.getOrDefault(false)

    private val architecture = Regex("(?<![a-z0-9])(arm64-v8a|arm64|armeabi-v7a|x86_64|x86|universal)(?![a-z0-9])")
    private val excluded = Regex("debug|android[-_]?test|qa", RegexOption.IGNORE_CASE)
    fun select(assets: List<Asset>, abis: List<String>): Asset? {
        val candidates = assets.filter { it.name.endsWith(".apk", true) && !excluded.containsMatchIn(it.name) && safeUrl(it.url) }
            .groupBy { asset ->
                val abi = architecture.findAll(asset.name.lowercase()).singleOrNull()?.value
                if (abi == "arm64") "arm64-v8a" else abi
            }
        return (abis + "universal").firstNotNullOfOrNull { candidates[it]?.firstOrNull() }
    }

    private val image = Regex("""!\[[^\]\n]*]\(([^\s)]+)[^)]*\)""")
    private val bannerName = Regex("(?:update-)?banner[.](png|jpe?g|webp)", RegexOption.IGNORE_CASE)

    fun parse(json: String, installed: String, abis: List<String>): Release? {
        val root = JSONObject(json)
        if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
        val tag = root.getString("tag_name")
        require(parts(tag) != null)
        if (!isNewer(tag, installed)) return null
        val page = root.getString("html_url")
        require(safeUrl(page) && page.startsWith("https://github.com/$REPO/releases/"))
        val body = root.optString("body", "").take(16000)
        val array = root.getJSONArray("assets")
        val assets = List(array.length()) { index ->
            val item = array.getJSONObject(index)
            Asset(item.getString("name"), item.getString("browser_download_url"), item.optLong("size"),
                if (item.isNull("digest")) null else item.getString("digest"))
        }
        val apk = select(assets, abis)
        val sums = apk?.let { file ->
            assets.firstOrNull { it.name.equals(file.name + ".sha256", true) || it.name.equals(file.name.dropLast(4) + ".sha256", true) }
                ?: assets.firstOrNull { it.name.equals("SHA256SUMS.txt", true) }
        }
        val banner = assets.firstOrNull { bannerName.matches(it.name) && safeUrl(it.url) }?.url
            ?: image.find(body)?.groupValues?.get(1)?.takeIf { safeUrl(it) }
        return Release(tag, page, image.replace(body, "").trim(), apk, sums, banner)
    }
}

internal object Checksums {
    private val hex = Regex("[0-9a-fA-F]{64}")
    fun digest(value: String) = value.takeIf { it.startsWith("sha256:", true) }?.substringAfter(':')?.takeIf(hex::matches)
    fun entry(text: String, name: String, single: Boolean): String? {
        if (single && hex.matches(text.trim())) return text.trim()
        return text.lineSequence().map { it.trim() }.filter {
            it.length > 65 && it[64].isWhitespace() && it.drop(64).trimStart().removePrefix("*").removePrefix("./") == name
        }.map { it.take(64) }.singleOrNull()?.takeIf(hex::matches)
    }
    fun matches(expected: String, bytes: ByteArray): Boolean = hex.matches(expected) &&
        MessageDigest.isEqual(ByteArray(32) { expected.substring(it * 2, it * 2 + 2).toInt(16).toByte() }, bytes)
}
