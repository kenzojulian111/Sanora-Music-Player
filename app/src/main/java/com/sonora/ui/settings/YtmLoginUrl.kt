package com.sonora.ui.settings

import java.net.URI

// Exact HTTPS authorities only. Reject userinfo, unusual ports and ambiguous URLs.
private fun loginHost(url: String?): String? {
    val uri = try { URI(url ?: return null) } catch (_: java.net.URISyntaxException) { return null }
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    val host = uri.host?.lowercase() ?: return null
    return host.takeIf { uri.rawAuthority.lowercase() in listOf(host, "$host:443") }
}

internal fun isYtmMusicUrl(url: String?) = loginHost(url) == "music.youtube.com"

internal fun isYtmLoginUrl(url: String?) = when (loginHost(url)) {
    "accounts.google.com", "accounts.youtube.com", "music.youtube.com" -> true
    else -> false
}
