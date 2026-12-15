package com.sonora.ytm

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Locale

/** Search result filters, as the `params` values the web client sends. */
enum class YtmSearchFilter(val params: String?) {
    ALL(null),
    SONG("EgWKAQIIAWoKEAkQBRAKEAMQBA=="),
    VIDEO("EgWKAQIQAWoKEAkQChAFEAMQBA=="),
    ALBUM("EgWKAQIYAWoKEAkQChAFEAMQBA=="),
    ARTIST("EgWKAQIgAWoKEAkQChAFEAMQBA=="),
}

/**
 * Minimal Innertube (youtubei) client for YouTube Music.
 *
 * WEB_REMIX against music.youtube.com for search/browse/library/home. It is
 * written for SONORA's existing stack (OkHttp + Gson) rather than porting a
 * Ktor client: requests are built with the same context the web client sends,
 * and authenticated requests are signed with Google's SAPISIDHASH scheme
 * derived from the stored session cookie — no long-lived token is minted.
 *
 * Stream URLs are not fetched here; see [YtmStreamResolver] (InnerTubeX).
 * The session is re-read from [store] on every request, so switching the
 * active account/profile in Settings takes effect on the very next call.
 */
class YtmInnerTubeClient(
    private val store: YtmAuthStore,
    private val http: OkHttpClient = sharedHttp,
) {
    @Volatile private var visitorData: String? = null
    @Volatile private var visitorDataForCookie: String? = null

    val isSignedIn: Boolean get() = store.isSignedIn

    /**
     * A visitor id for this session, minted if there isn't one yet. A captured
     * (session-bound) id from the login page outranks an anonymous one and is
     * never replaced by it.
     */
    suspend fun ensureVisitorData(refresh: Boolean = false): String? {
        val captured = store.activeProfileWithSession()?.second?.visitorData
        if (!captured.isNullOrBlank()) return captured
        val cookieKey = store.activeSession()?.cookie?.let { sha256(it).take(16) }
        if (!refresh && visitorData != null && visitorDataForCookie == cookieKey) return visitorData
        val fetched = runCatching { fetchVisitorData() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        if (fetched != null) {
            visitorData = fetched
            visitorDataForCookie = cookieKey
        }
        return visitorData
    }

    private suspend fun fetchVisitorData(): String? {
        val body = withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("https://www.youtube.com/sw.js_data")
                .header("User-Agent", WEB_USER_AGENT)
                .build()
            http.newCall(request).execute().use { it.body?.string() }
        } ?: return null
        // Anti-hijacking prefix, then plain nested arrays: the id is found by
        // shape (protobuf-in-base64) rather than by a path that would rot.
        val payload = JsonParser.parseString(body.substringAfter("\n", body.drop(5)))
        return findVisitorData(payload)
    }

    private fun findVisitorData(element: JsonElement): String? = when {
        element.isJsonArray -> element.asJsonArray.firstNotNullOfOrNull { findVisitorData(it) }
        element.isJsonPrimitive -> element.asString.takeIf { VISITOR_DATA.matches(it) }
        else -> null
    }

    // ---- Public API ---------------------------------------------------------

    suspend fun search(query: String, filter: YtmSearchFilter = YtmSearchFilter.ALL): JsonObject =
        post("search") { body ->
            body.addProperty("query", query)
            filter.params?.let { body.addProperty("params", it) }
        }

    suspend fun browse(browseId: String, params: String? = null): JsonObject =
        post("browse") { body ->
            body.addProperty("browseId", browseId)
            params?.let { body.addProperty("params", it) }
        }

    /** The next page of a paged browse response (~100 rows at a time). */
    suspend fun browseContinuation(token: String): JsonObject =
        post("browse", query = mapOf("ctoken" to token, "continuation" to token, "type" to "next")) { body ->
            body.addProperty("continuation", token)
        }

    /**
     * The watch queue YouTube Music would play after [videoId] — the
     * "RDAMVM" radio mix. Used for autoplay past the last queued track.
     */
    suspend fun next(videoId: String, playlistId: String? = null): JsonObject =
        post("next") { body ->
            body.addProperty("videoId", videoId)
            body.addProperty("playlistId", playlistId ?: "RDAMVM$videoId")
            body.addProperty("isAudioOnly", true)
        }

    /** Signed-in profile: display name, email/handle and avatar. */
    suspend fun accountMenu(): JsonObject = post("account/account_menu") {}

    /**
     * Every channel the active session can act as (own channel first, then
     * brand channels), each with the `pageIdToken`/`datasyncIdToken` a request
     * made *as* that channel needs.
     */
    suspend fun accountsList(): JsonObject = post("account/accounts_list") {}

    // ---- Request plumbing ---------------------------------------------------

    private suspend fun post(
        endpoint: String,
        query: Map<String, String> = emptyMap(),
        bodyExtras: (JsonObject) -> Unit,
    ): JsonObject {
        val session = store.activeProfileWithSession()
        val cookie = session?.first?.cookie
        val profile = session?.second
        val clientVersion = profile?.clientVersion ?: FALLBACK_CLIENT_VERSION
        val visitor = ensureVisitorData()
        val language = Locale.getDefault().language.ifBlank { "en" }
        val region = Locale.getDefault().country.ifBlank { "US" }

        val body = JsonObject()
        val context = JsonObject()
        val client = JsonObject()
        client.addProperty("clientName", "WEB_REMIX")
        client.addProperty("clientVersion", clientVersion)
        client.addProperty("hl", language)
        client.addProperty("gl", region)
        visitor?.let { client.addProperty("visitorData", it) }
        context.add("client", client)
        val user = JsonObject()
        user.addProperty("lockedSafetyMode", false)
        // Only ever a value read back from a page that reported itself signed
        // in: Google answers an onBehalfOfUser it cannot tie to the cookie
        // with 401.
        profile?.dataSyncId?.let { user.addProperty("onBehalfOfUser", it) }
        context.add("user", user)
        val requestObj = JsonObject()
        requestObj.addProperty("useSsl", true)
        context.add("request", requestObj)
        body.add("context", context)
        bodyExtras(body)

        val url = buildString {
            append("$MUSIC_BASE/$endpoint?prettyPrint=false&hl=$language")
            query.forEach { (k, v) -> append("&$k=").append(java.net.URLEncoder.encode(v, "UTF-8")) }
        }
        val builder = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("X-Origin", MUSIC_ORIGIN)
            .header("Origin", MUSIC_ORIGIN)
            .header("Referer", "$MUSIC_ORIGIN/")
            .header("X-YouTube-Client-Name", WEB_REMIX_CLIENT_ID)
            .header("X-YouTube-Client-Version", clientVersion)
            .header("Accept-Language", "$language-${region.uppercase(Locale.ROOT)},en;q=0.8")
            .header("User-Agent", WEB_USER_AGENT)
        visitor?.let { builder.header("X-Goog-Visitor-Id", it) }
        if (cookie != null) {
            builder.header("Cookie", cookie)
            builder.header("X-Goog-AuthUser", profile?.authUser ?: "0")
            profile?.pageId?.let { builder.header("X-Goog-PageId", it) }
            sapisidFrom(cookie)?.let { builder.header("Authorization", sapisidHash(it)) }
        }

        val response = withRetry {
            withContext(Dispatchers.IO) {
                http.newCall(builder.build()).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (resp.code != 200) throw IOException("Innertube $endpoint HTTP ${resp.code}")
                    JsonParser.parseString(text).asJsonObject
                }
            }
        }
        // Browse responses sometimes carry a fresher visitor id; adopt it only
        // when we have none — a session-bound id outranks an anonymous one.
        if (visitorData == null) {
            response.getAsJsonObject("responseContext")?.get("visitorData")?.asString
                ?.takeIf { it.isNotBlank() }
                ?.let { visitorData = it }
        }
        return response
    }

    /**
     * Transport failures get another attempt (a connection reset on mobile
     * data is weather, not information); an HTTP error status is an answer
     * and is never retried. Timeouts are not retried either — repeating a
     * request that simply ran out of time only makes it slower. Cancellation
     * propagates immediately.
     */
    private suspend fun <T> withRetry(attempts: Int = 3, block: suspend () -> T): T {
        var backoff = 500L
        repeat(attempts - 1) {
            try {
                return block()
            } catch (e: SocketTimeoutException) {
                throw e
            } catch (e: IOException) {
                // fall through to backoff
            }
            delay(backoff)
            backoff *= 2
        }
        return block()
    }

    companion object {
        private const val MUSIC_BASE = "https://music.youtube.com/youtubei/v1"
        private const val MUSIC_ORIGIN = "https://music.youtube.com"
        private const val WEB_REMIX_CLIENT_ID = "67"

        /** Fallback WEB_REMIX version until a captured page reports the live one. */
        private const val FALLBACK_CLIENT_VERSION = "1.20250101.01.00"

        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

        /** Protobuf-in-base64; always this shape, and nothing else in there is. */
        private val VISITOR_DATA = Regex("""Cg[A-Za-z0-9_%-]{40,}""")

        private val httpInstance by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                .build()
        }
        private val sharedHttp: OkHttpClient get() = httpInstance

        /** The first signing secret in a cookie header, by documented preference order. */
        internal fun sapisidFrom(cookieHeader: String): String? {
            val jar = cookieHeader.split(';').mapNotNull { entry ->
                val name = entry.substringBefore('=').trim()
                val value = entry.substringAfter('=', "").trim()
                if (name.isEmpty() || value.isEmpty()) null else name to value
            }.toMap()
            return SAPISID_NAMES.firstNotNullOfOrNull { jar[it] }
        }

        private val SAPISID_NAMES = listOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

        internal fun sapisidHash(sapisid: String, origin: String = MUSIC_ORIGIN, timestampSeconds: Long = System.currentTimeMillis() / 1000): String {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest("$timestampSeconds $sapisid $origin".toByteArray())
                .joinToString("") { "%02x".format(Locale.ROOT, it) }
            return "SAPISIDHASH ${timestampSeconds}_$digest"
        }

        private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray()).joinToString("") { "%02x".format(Locale.ROOT, it) }
    }
}
