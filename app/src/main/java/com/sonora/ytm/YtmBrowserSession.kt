package com.sonora.ytm

import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage

/** What the in-app YouTube browser is being opened for. */
enum class YtmWebSessionMode {
    /** No usable session yet: sign in to Google. */
    SIGN_IN,

    /**
     * Already signed in, but on the wrong channel. Opens YouTube Music itself
     * so its own Accounts switcher can be used, and takes the session from
     * whatever page the listener ends up on.
     */
    SWITCH_CHANNEL,
}

/**
 * The WebView's own cookie jar, which is not the app's.
 *
 * These are separate stores: signing out of SONORA forgets the cookie the app
 * makes requests with, and leaves the browser's copy untouched. The next
 * sign-in would then be recognised immediately and hand back the cookie of
 * the account that was just signed out of — a sign-in screen that cannot be
 * used to sign in as anyone else.
 */
object YtmBrowserSession {

    /**
     * Makes the in-app YouTube page use a saved account without asking Google
     * to sign any account out. The WebView has one process-wide jar, so the
     * jar is replaced with the selected account's snapshot before loading
     * YouTube Music (for the channel picker).
     */
    fun installGoogleCookies(cookieHeader: String) {
        clearGoogleCookies()
        val manager = runCatching { CookieManager.getInstance() }.getOrElse {
            Log.w(TAG, "no cookie manager to restore: ${it::class.simpleName}")
            return
        }
        val entries = cookieHeader.split(';').mapNotNull { entry ->
            val name = entry.substringBefore('=').trim()
            val value = entry.substringAfter('=', "").trim()
            if (name.isEmpty() || value.isEmpty()) null else "$name=$value; Path=/; Secure"
        }
        YOUTUBE_ORIGINS.forEach { origin ->
            entries.forEach { cookie -> manager.setCookie(origin, cookie) }
        }
        runCatching { manager.flush() }
        Log.d(TAG, "restored ${entries.size} browser cookies for the selected account")
    }

    /**
     * Forgets the Google login the in-app browser is holding. Google's cookies
     * only, by name, rather than `removeAllCookies`: the same jar is shared
     * with the other provider browsers, and signing out of YouTube Music is
     * not a reason to sign out of those.
     */
    fun clearGoogleCookies() {
        // Best effort throughout. CookieManager needs a WebView provider; where
        // there is none, signing out must not crash — the next sign-in is just
        // less convenient.
        val manager = runCatching { CookieManager.getInstance() }.getOrElse {
            Log.w(TAG, "no cookie manager to clear: ${it::class.simpleName}")
            return
        }
        var cleared = 0
        GOOGLE_ORIGINS.forEach { origin ->
            val jar = manager.getCookie(origin) ?: return@forEach
            val host = origin.substringAfter("://")
            jar.split(';').forEach { entry ->
                val name = entry.substringBefore('=').trim()
                if (name.isEmpty()) return@forEach
                // Both the host-only and the domain-wide form: a cookie set on
                // `.google.com` is not removed by expiring it on the host.
                val expired = "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0"
                manager.setCookie(origin, "$expired; Path=/")
                manager.setCookie(origin, "$expired; Path=/; Domain=$host")
                manager.setCookie(origin, "$expired; Path=/; Domain=.$host")
                manager.setCookie(origin, "$expired; Path=/accounts")
                manager.setCookie(origin, "$expired; Path=/ServiceLogin")
                cleared++
            }
        }
        runCatching {
            val storage = WebStorage.getInstance()
            GOOGLE_ORIGINS.forEach { origin -> storage.deleteOrigin(origin) }
            manager.flush()
        }
        Log.d(TAG, "cleared $cleared browser cookies for Google")
    }

    private const val TAG = "SonoraYtm"

    private val GOOGLE_ORIGINS = listOf(
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
        "https://accounts.google.com",
        "https://www.google.com",
        "https://google.com",
    )

    private val YOUTUBE_ORIGINS = listOf(
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
    )
}
