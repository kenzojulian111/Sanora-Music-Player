package com.sonora.ui.settings

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.google.gson.JsonParser
import com.sonora.ytm.CapturedYtmSession
import com.sonora.ytm.YtmAuthStore
import com.sonora.ytm.YtmBrowserSession
import com.sonora.ytm.YtmWebSessionMode
import com.sonora.ytm.normalizeDataSyncId

private const val MUSIC_ORIGIN = "https://music.youtube.com"

private const val LOGIN_URL =
    "https://accounts.google.com/ServiceLogin" +
        "?ltmpl=music&service=youtube&prompt=select_account" +
        "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

/**
 * In-app Google sign-in for YouTube Music, and the way to change which
 * channel it listens as.
 *
 * [YtmWebSessionMode.SIGN_IN] loads the standard Google web login with
 * `continue=music.youtube.com`. The user authenticates directly against
 * accounts.google.com (2FA, passkeys etc. all work — it's the real page).
 * The browser's local Google cookies are cleared on the way in without
 * visiting Google's logout endpoint, so adding an account cannot invalidate
 * a previously saved session.
 *
 * [YtmWebSessionMode.SWITCH_CHANNEL] keeps those cookies and opens YouTube
 * Music itself, so the listener can use the avatar menu's own Accounts list.
 * Nothing is taken automatically there: the session is read when they say
 * so, by raising [captureRequest].
 *
 * Either way what is read is the page's own `ytcfg`, not a guess made later
 * from a server-side fetch. The credential itself never passes through app
 * code beyond the cookie jar.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun YtmLoginScreen(
    mode: YtmWebSessionMode,
    /** Cookie snapshot to install before opening an existing account's channel picker. */
    initialCookie: String? = null,
    onCaptured: (CapturedYtmSession) -> Unit,
    modifier: Modifier = Modifier,
    /** Raise to take the session from the page as it stands. Ignored at its initial value. */
    captureRequest: Int = 0,
    /** Told when a capture was asked for and there was no session to take. */
    onCaptureUnavailable: () -> Unit = {},
    /** True once a signed-in YouTube Music page is available for confirmation. */
    onPageReady: (Boolean) -> Unit = {},
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    val currentOnCaptured by rememberUpdatedState(onCaptured)
    val currentOnUnavailable by rememberUpdatedState(onCaptureUnavailable)
    val currentOnPageReady by rememberUpdatedState(onPageReady)

    LaunchedEffect(captureRequest) {
        if (captureRequest == 0) return@LaunchedEffect
        val view = webView
        if (view == null) currentOnUnavailable()
        else captureFrom(view, currentOnCaptured, currentOnUnavailable)
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            // Devices without a WebView provider (stripped ROMs, some Go
            // phones) throw on WebView creation — degrade to unavailable
            // instead of crashing the composition.
            try {
            if (mode == YtmWebSessionMode.SIGN_IN) {
                YtmBrowserSession.clearGoogleCookies()
            } else {
                initialCookie?.let(YtmBrowserSession::installGoogleCookies)
            }
            WebView(context).apply {
                if (mode == YtmWebSessionMode.SIGN_IN) {
                    clearCache(true)
                    clearHistory()
                    clearFormData()
                }
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                        !isYtmLoginUrl(request.url.toString())

                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                        currentOnPageReady(false)
                        if (!isYtmLoginUrl(url)) view.stopLoading()
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        // Reaching the Music origin only enables confirmation.
                        // A multi-channel login can still be waiting for the
                        // listener to choose an identity on this very page.
                        currentOnPageReady(isYtmMusicUrl(url) && isYtmMusicUrl(view?.url))
                    }
                }

                webView = this
                loadUrl(if (mode == YtmWebSessionMode.SIGN_IN) LOGIN_URL else "$MUSIC_ORIGIN/")
            }
            } catch (_: Throwable) {
                currentOnUnavailable()
                android.view.View(context)
            }
        },
    )
}

/**
 * Takes the session from [view], if it is holding one. Returns without
 * capturing when the cookie jar has no signing secret yet — the page is
 * mid-login, or is not a YouTube page at all — and the caller leaves the
 * screen open rather than saving something that cannot sign a request.
 */
private fun captureFrom(
    view: WebView,
    onCaptured: (CapturedYtmSession) -> Unit,
    onUnavailable: () -> Unit,
) {
    if (!isYtmMusicUrl(view.url)) {
        onUnavailable()
        return
    }
    val cookies = CookieManager.getInstance().getCookie(MUSIC_ORIGIN)
    if (cookies == null || !YtmAuthStore.hasApiSid(cookies)) {
        onUnavailable()
        return
    }
    // Flushed here rather than left to the WebView's own schedule: the screen
    // is usually closing in the next frame, and a cookie jar written after
    // that is a jar the next sign-in reads instead of this one.
    CookieManager.getInstance().flush()

    view.evaluateJavascript(YTCFG_PROBE) { raw ->
        val config = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
        val loggedIn = config?.get("loggedIn")?.let { !it.isJsonNull && it.asString == "true" } == true
        if (!isYtmMusicUrl(view.url) || config == null || !loggedIn) {
            onUnavailable()
            return@evaluateJavascript
        }
        fun string(key: String) = config.get(key)
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString?.takeIf { it.isNotBlank() }
        val pageId = string("pageId")
        onCaptured(
            CapturedYtmSession(
                cookie = cookies,
                // A delegated identity is the most specific answer the live
                // page can give. Otherwise normalise its DATASYNC_ID.
                dataSyncId = pageId ?: normalizeDataSyncId(string("dataSyncId")),
                pageId = pageId,
                authUser = string("authUser"),
                visitorData = string("visitorData"),
                clientVersion = string("clientVersion"),
                loggedIn = true,
            )
        )
    }
}

/**
 * The identity of the page as the page itself has it. Returns an object so
 * the WebView serialises it cleanly; a page without `ytcfg` (an error page,
 * a redirect that hasn't landed) returns null, which is a fine answer.
 */
private const val YTCFG_PROBE = """
(function () {
  try {
    if (!window.ytcfg || !window.ytcfg.get) return null;
    var get = function (key) {
      var value = window.ytcfg.get(key);
      return (value === undefined || value === null || value === '') ? null : String(value);
    };
    return {
      loggedIn: String(!!window.ytcfg.get('LOGGED_IN')),
      pageId: get('DELEGATED_SESSION_ID'),
      dataSyncId: get('DATASYNC_ID'),
      authUser: get('SESSION_INDEX'),
      visitorData: get('VISITOR_DATA'),
      clientVersion: get('INNERTUBE_CLIENT_VERSION')
    };
  } catch (e) {
    return null;
  }
})()
"""
