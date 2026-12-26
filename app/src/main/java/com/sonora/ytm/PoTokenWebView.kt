package com.sonora.ytm

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import androidx.collection.ArrayMap
import com.sonora.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Headers.Companion.toHeaders
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A hidden WebView running YouTube's BotGuard challenge page
 * ([PO_TOKEN_HTML]) with network loads blocked; the challenge round-trips
 * (Create / GenerateIT) are made with OkHttp from Kotlin and the answers are
 * handed back to the page as JavaScript.
 *
 * Adapted for SONORA from the reference minter's design: single-shot guarded
 * init continuation, per-call unique continuation keys (concurrent mints for
 * the same video must not orphan each other), and transient-vs-broken
 * WebView failure distinction — a renderer that dies after a successful init
 * is recreated by the caller, never treated as a permanently broken WebView.
 */
class PoTokenWebView private constructor(
    context: Context,
    // to be used exactly once only during initialization!
    private val continuation: Continuation<PoTokenWebView>,
) : PoTokenMinter {
    private val webView = WebView(context)
    private val scope = MainScope()

    // Guards the single-shot init continuation: initialization errors can
    // arrive from several paths and a second resume throws.
    private val initResumed = AtomicBoolean(false)

    @Volatile
    private var closed = false

    /**
     * Set when the renderer died or a generate timed out. The render-gone
     * callback isn't delivered reliably enough on its own; callers check
     * this to recreate immediately.
     */
    @Volatile
    override var isDead: Boolean = false
        private set

    private val poTokenContinuations =
        Collections.synchronizedMap(ArrayMap<String, Continuation<String>>())
    private val requestCounter = AtomicLong()
    private val exceptionHandler = CoroutineExceptionHandler { _, t ->
        onInitializationErrorCloseAndCancel(t)
    }
    private lateinit var expirationInstant: Instant

    init {
        val webViewSettings = webView.settings
        // JS is the whole point of this page.
        @Suppress("SetJavaScriptEnabled")
        webViewSettings.javaScriptEnabled = true
        webViewSettings.userAgentString = USER_AGENT
        webViewSettings.blockNetworkLoads = true // the WebView does not need internet access

        webViewSettings.allowFileAccess = false
        webViewSettings.allowContentAccess = false
        webView.addJavascriptInterface(this, JS_INTERFACE)

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (BuildConfig.DEBUG) Log.d(TAG, "JS level=${m.messageLevel()} line=${m.lineNumber()}")
                if (m.message().contains("Uncaught")) {
                    val fmt = "Uncaught JavaScript error at line ${m.lineNumber()}"
                    if (initResumed.get()) {
                        // Post-init: an uncaught error here comes from Google's
                        // remotely-served botguard/minter JS — transient, NOT a
                        // BadWebViewException (which would permanently disable
                        // poTokens for the session in PoTokenGenerator).
                        Log.e(TAG, "Uncaught JavaScript error after initialization")
                        isDead = true
                        val exception = PoTokenException(fmt)
                        close()
                        popAllPoTokenContinuations().forEach { (_, cont) ->
                            runCatching { cont.resumeWithException(exception) }
                        }
                    } else {
                        val exception = BadWebViewException(fmt)
                        Log.e(TAG, "This WebView implementation is unavailable")
                        onInitializationErrorCloseAndCancel(exception)
                        popAllPoTokenContinuations().forEach { (_, cont) ->
                            runCatching { cont.resumeWithException(exception) }
                        }
                    }
                }
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            // Only the app-supplied inline document needs this bridge. Never follow links.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                val didCrash = runCatching { detail.didCrash() }.getOrNull()
                Log.e(TAG, "PoToken WebView render process gone (didCrash=$didCrash)")
                isDead = true
                // Transient (OOM kill under memory pressure), NOT a
                // BadWebViewException — that would permanently disable poTokens.
                val exception = PoTokenException("WebView render process gone (didCrash=$didCrash)")
                onInitializationErrorCloseAndCancel(exception)
                popAllPoTokenContinuations().forEach { (_, cont) ->
                    runCatching { cont.resumeWithException(exception) }
                }
                // Consume the event so the framework doesn't kill the app process.
                return true
            }
        }
    }

    /**
     * Must be called right after instantiating to load BotGuard, run it, and
     * obtain an `integrityToken`.
     */
    private fun loadHtmlAndObtainBotguard() {
        scope.launch(exceptionHandler) {
            // Calls downloadAndRunBotguard() when the page has finished loading.
            val data = PO_TOKEN_HTML.replaceFirst("</script>", "\n$JS_INTERFACE.downloadAndRunBotguard()</script>")
            webView.loadDataWithBaseURL("https://www.youtube.com", data, "text/html", "utf-8", null)
        }
    }

    @JavascriptInterface
    fun downloadAndRunBotguard() {
        makeBotguardServiceRequest(
            "https://www.youtube.com/api/jnn/v1/Create",
            "[ \"$REQUEST_KEY\" ]",
        ) { responseBody ->
            val parsedChallengeData = parseChallengeData(responseBody)
            webView.evaluateJavascript(
                """try {
                    data = $parsedChallengeData
                    runBotGuard(data).then(function (result) {
                        this.webPoSignalOutput = result.webPoSignalOutput
                        $JS_INTERFACE.onRunBotguardResult(result.botguardResponse)
                    }, function (error) {
                        $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                    })
                } catch (error) {
                    $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                }""",
                null
            )
        }
    }

    @JavascriptInterface
    fun onJsInitializationError(error: String) {
        if (BuildConfig.DEBUG) Log.e(TAG, "PO-token JavaScript initialization failed")
        onInitializationErrorCloseAndCancel(PoTokenException("JavaScript callback failed"))
    }

    @JavascriptInterface
    fun onRunBotguardResult(botguardResponse: String) {
        makeBotguardServiceRequest(
            "https://www.youtube.com/api/jnn/v1/GenerateIT",
            org.json.JSONArray().put(REQUEST_KEY).put(botguardResponse).toString(),
        ) { responseBody ->
            try {
                val (integrityToken, expirationTimeInSeconds) = parseIntegrityTokenData(responseBody)
                // Leave 10 minutes of margin just to be sure.
                expirationInstant = Instant.now().plusSeconds(expirationTimeInSeconds).minus(10, ChronoUnit.MINUTES)
                webView.evaluateJavascript(
                    """try {
                        console.log('[JS] Setting integrityToken and calling createPoTokenMinter...');
                        this.integrityToken = $integrityToken
                        console.log('[JS] integrityToken set, now calling createPoTokenMinter...');
                        createPoTokenMinter(webPoSignalOutput, integrityToken).then(function() {
                            console.log('[JS] createPoTokenMinter .then() resolved!');
                            $JS_INTERFACE.onMinterCreated()
                        }).catch(function(error) {
                            console.log('[JS] createPoTokenMinter .catch() error: ' + error);
                            $JS_INTERFACE.onJsInitializationError(error + "\n" + (error.stack || ''))
                        })
                    } catch (error) {
                        console.log('[JS] createPoTokenMinter SYNC error: ' + error);
                        $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                    }""",
                    null
                )
            } catch (e: Exception) {
                onInitializationErrorCloseAndCancel(PoTokenException("parseIntegrityTokenData failed: ${e.message}"))
            }
        }
    }

    @JavascriptInterface
    fun onMinterCreated() {
        Log.d(TAG, "poToken minter created successfully, initialization complete")
        if (initResumed.compareAndSet(false, true)) {
            continuation.resume(this)
        }
    }

    // ---- Obtaining poTokens ---------------------------------------------------

    override suspend fun generatePoToken(identifier: String): String {
        if (isDead || closed) {
            throw PoTokenException("PoToken WebView is dead/closed — instance must be recreated")
        }
        // Continuations are keyed by a per-call unique key, not the raw
        // identifier: concurrent calls for the same videoId would otherwise
        // overwrite each other's continuation and orphan one caller.
        val requestKey = "$identifier#${requestCounter.incrementAndGet()}"
        return try {
            resumeWebView()
            withTimeout(GENERATE_TIMEOUT_MS) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine { cont ->
                        poTokenContinuations[requestKey] = cont
                        // Any cancellation (playback stopped, scope gone) must
                        // not leave the caller pinned in the map forever.
                        cont.invokeOnCancellation { poTokenContinuations.remove(requestKey) }
                        // The IIFE keeps requestKey/u8Identifier lexically
                        // captured per call for the same reason as above.
                        webView.evaluateJavascript(
                            """(function() {
                                var requestKey = ${org.json.JSONObject.quote(requestKey)}
                                try {
                                    var u8Identifier = ${stringToU8(identifier)}
                                    obtainPoToken(u8Identifier).then(function(poTokenU8) {
                                        $JS_INTERFACE.onObtainPoTokenResult(requestKey, poTokenU8.join(","))
                                    }).catch(function(error) {
                                        $JS_INTERFACE.onObtainPoTokenError(requestKey, error + "\n" + (error.stack || ''))
                                    })
                                } catch (error) {
                                    $JS_INTERFACE.onObtainPoTokenError(requestKey, error + "\n" + error.stack)
                                }
                            })()""",
                            null
                        )
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            isDead = true
            poTokenContinuations.remove(requestKey)
            Log.e(TAG, "PO-token generation timed out after ${GENERATE_TIMEOUT_MS}ms")
            throw PoTokenException("poToken generation timed out after ${GENERATE_TIMEOUT_MS}ms")
        } finally {
            pauseWebView()
        }
    }

    @JavascriptInterface
    fun onObtainPoTokenError(requestKey: String, error: String) {
        if (BuildConfig.DEBUG) Log.e(TAG, "PO-token JavaScript callback failed")
        // Always transient here: the minter already created successfully, so
        // an error comes from Google's challenge data, not a broken WebView.
        poTokenContinuations.remove(requestKey)?.resumeWithException(PoTokenException("JavaScript callback failed"))
    }

    @JavascriptInterface
    fun onObtainPoTokenResult(requestKey: String, poTokenU8: String) {
        val poToken = try {
            u8ToBase64(poTokenU8)
        } catch (t: Throwable) {
            poTokenContinuations.remove(requestKey)?.resumeWithException(t)
            return
        }
        poTokenContinuations.remove(requestKey)?.resume(poToken)
    }

    override val isExpired: Boolean
        get() = Instant.now().isAfter(expirationInstant)

    // ---- Internals --------------------------------------------------------------

    private fun popAllPoTokenContinuations(): Map<String, Continuation<String>> {
        // synchronizedMap only guards individual calls, not iteration.
        return synchronized(poTokenContinuations) {
            poTokenContinuations.toMap().also { poTokenContinuations.clear() }
        }
    }

    private fun makeBotguardServiceRequest(
        url: String,
        data: String,
        handleResponseBody: (String) -> Unit,
    ) {
        scope.launch(exceptionHandler) {
            val request = okhttp3.Request.Builder()
                .post(data.toRequestBody())
                .headers(
                    mapOf(
                        "User-Agent" to USER_AGENT,
                        "Accept" to "application/json",
                        "Content-Type" to "application/json+protobuf",
                        "x-goog-api-key" to GOOGLE_API_KEY,
                        "x-user-agent" to "grpc-web-javascript/0.1",
                    ).toHeaders()
                )
                .url(url)
                .build()
            // .use{} so the response is closed on the non-200 path too.
            val (httpCode, body) = withContext(Dispatchers.IO) {
                httpClient.newCall(request).execute().use { response ->
                    response.code to if (response.code == 200) response.body?.string() else null
                }
            }
            if (body.isNullOrEmpty()) {
                onInitializationErrorCloseAndCancel(PoTokenException("Invalid botguard response (code=$httpCode, empty body)"))
            } else {
                handleResponseBody(body)
            }
        }
    }

    private fun onInitializationErrorCloseAndCancel(error: Throwable) {
        close()
        if (initResumed.compareAndSet(false, true)) {
            runCatching { continuation.resumeWithException(error) }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        // WebView methods must run on the thread that created the WebView
        // (main), but some callers arrive on the JavaBridge thread.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            destroyWebView()
        } else {
            Handler(Looper.getMainLooper()).post { destroyWebView() }
        }
    }

    @MainThread
    /** Pauses the hidden WebView so its renderer/RenderThread stops drawing
 *  work while no token is being minted (it otherwise lives for the whole
 *  process lifetime, which showed up as extra RenderThreads in profiling). */
    fun pauseWebView() {
        runCatching {
            webView.stopLoading()
            webView.onPause()
            webView.pauseTimers()
        }.onFailure { Log.w(TAG, "PO-token WebView pause failed type=${it::class.simpleName ?: "unknown"}") }
    }

    fun resumeWebView() {
        runCatching {
            webView.resumeTimers()
            webView.onResume()
        }.onFailure { Log.w(TAG, "PO-token WebView resume failed type=${it::class.simpleName ?: "unknown"}") }
    }

    private fun destroyWebView() {
        runCatching {
            webView.clearHistory()
            webView.clearCache(true)
            webView.removeJavascriptInterface(JS_INTERFACE)
            webView.loadUrl("about:blank")
            webView.onPause()
            webView.removeAllViews()
            webView.destroy()
        }.onFailure { Log.w(TAG, "PO-token WebView teardown failed type=${it::class.simpleName ?: "unknown"}") }
    }

    companion object {
        private const val TAG = "SonoraPoToken"
        // Supplied via BuildConfig from the gitignored local.properties
        // (youtubeBotguardApiKey) or -PYOUTUBE_BOTGUARD_API_KEY; see app/build.gradle.kts.
        private val GOOGLE_API_KEY = BuildConfig.YOUTUBE_BOTGUARD_API_KEY
        private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"
        private const val JS_INTERFACE = "PoTokenWebView"

        // Init does network round-trips (botguard Create/GenerateIT) + JS
        // execution; a WebView that hasn't finished after this long is dead.
        private const val INIT_TIMEOUT_MS = 45_000L

        // A live renderer mints a poToken in well under a second.
        private const val GENERATE_TIMEOUT_MS = 15_000L

        private val httpClient: OkHttpClient by lazy { OkHttpClient() }

        suspend fun getNewPoTokenGenerator(context: Context): PoTokenWebView {
            var created: PoTokenWebView? = null
            try {
                return withTimeout(INIT_TIMEOUT_MS) {
                    withContext(Dispatchers.Main) {
                        suspendCancellableCoroutine { cont ->
                            val potWv = PoTokenWebView(context, cont)
                            created = potWv
                            potWv.loadHtmlAndObtainBotguard()
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "PoTokenWebView init timed out after ${INIT_TIMEOUT_MS}ms")
                closeQuietly(created)
                throw PoTokenException("PoTokenWebView init timed out after ${INIT_TIMEOUT_MS}ms")
            } catch (e: CancellationException) {
                closeQuietly(created)
                throw e
            }
        }

        private suspend fun closeQuietly(potWv: PoTokenWebView?) {
            if (potWv == null) return
            withContext(NonCancellable + Dispatchers.Main) {
                potWv.initResumed.set(true)
                potWv.close()
            }
        }
    }
}
