package com.sonora.addon

import android.util.Log
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Something about this addon or its URL that trying again will not fix. */
class AddonException(message: String) : Exception(message)

/** The addon is momentarily not answering — down, overloaded, rate limiting. */
class AddonUnavailable(message: String) : Exception(message)

/** The addon answered, and does not have what was asked for. A miss, not a fault. */
class AddonNotFound : Exception("Not held by this addon")

/**
 * One addon server, and every question SONORA knows how to ask it.
 *
 * Three endpoints, all GETs returning JSON, nothing executed on this side:
 * `GET /manifest.json`, `GET /search?q=…`, `GET /stream/{id}`. This is the
 * same protocol BitChord/ReChord add-ons speak, so an addon configured there
 * works here unchanged — with one exception: add-ons gated behind
 * `bitchordAuth` (device verification for the genuine BitChord app) are
 * refused with a clear message instead of being faked.
 *
 * [pickedQuality] supplies the listener's chosen `quality` value for this
 * addon, or null for its first listed option.
 */
class AddonClient(
    rawBaseUrl: String,
    private val pickedQuality: () -> String? = { null },
) {
    /** Where this addon lives, with `/manifest.json` and trailing slashes off. */
    val baseUrl: String = normalizeBase(rawBaseUrl)

    private var cachedManifest: AddonManifest? = null
    private var manifestFetchedAtMs = 0L

    @Volatile
    private var quietUntilMs = 0L

    // ── Manifest ──────────────────────────────────────────────────────────

    suspend fun manifest(): Result<AddonManifest> {
        val cached = cachedManifest
        if (cached != null && System.currentTimeMillis() - manifestFetchedAtMs < MANIFEST_TTL_MS) {
            return Result.success(cached)
        }
        return runCatching {
            val manifest = fetchJson(manifestUrl(baseUrl)).let { body ->
                val obj = runCatching { JsonParser.parseString(body).asJsonObject }
                    .getOrElse { throw AddonException("That URL answered, but not with an addon manifest") }
                AddonManifest.fromJson(obj)
            }
            if (manifest.id.isBlank()) {
                throw AddonException("That URL answered, but not with an addon manifest")
            }
            if (!manifest.isPlayable) {
                val declared = manifest.resources.joinToString(", ")
                throw AddonException("This addon declares $declared — SONORA needs search")
            }
            if (manifest.requiresBitChordAuth) {
                throw AddonException(AUTH_REQUIRED_MESSAGE)
            }
            cachedManifest = manifest
            manifestFetchedAtMs = System.currentTimeMillis()
            manifest
        }.recoverCatching { failure ->
            if (failure is AddonNotFound) throw AddonException("No manifest at that URL")
            throw failure
        }
    }

    /** Whether the search endpoint answers, asked without a manifest. */
    suspend fun probeSearch(): Result<Int> =
        runCatching { fetchJson(endpoint(listOf("search"), mapOf("q" to PROBE_QUERY))) }
            .map { body ->
                runCatching {
                    JsonParser.parseString(body).asJsonObject.getAsJsonArray("tracks")?.size() ?: 0
                }.getOrDefault(0)
            }

    // ── Search ────────────────────────────────────────────────────────────

    suspend fun search(query: String, tier: String): Result<List<AddonTrack>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return Result.success(emptyList())
        val params = settingsFor(tier)
        return runCatching {
            val body = fetchJson(endpoint(listOf("search"), params + ("q" to trimmed)))
            val obj = JsonParser.parseString(body).asJsonObject
            obj.getAsJsonArray("tracks")?.mapNotNull { element ->
                element.takeIf { it.isJsonObject }?.asJsonObject?.let(AddonTrack::fromJson)
            }.orEmpty()
        }
    }

    // ── Stream ────────────────────────────────────────────────────────────

    suspend fun stream(trackId: String, tier: String): Result<AddonStream> {
        val params = settingsFor(tier)
        return runCatching {
            val body = fetchJson(endpoint(listOf("stream", trackId), params))
            AddonStream.fromJson(JsonParser.parseString(body).asJsonObject)
        }
    }

    // ── Settings passthrough ──────────────────────────────────────────────

    /**
     * The query parameters that travel with every request: the addon's own
     * declared defaults first, then `quality` set to what is actually being
     * asked for, mapped through the addon's own option vocabulary when it
     * enumerates one.
     */
    private suspend fun settingsFor(tier: String): Map<String, String> {
        val manifest = manifest().getOrNull()
        val declared = manifest?.settings.orEmpty()
        val params = LinkedHashMap<String, String>()
        declared.forEach { setting ->
            val key = setting.key.takeIf { it.isNotBlank() } ?: return@forEach
            setting.defaultValue?.let { params[key] = it }
        }
        if (tier.isNotBlank()) {
            val options = declared.firstOrNull { it.key == QUALITY_KEY }
                ?.options.orEmpty()
                .mapNotNull { it.value }
            val chosen = when {
                tier != AddonStream.TIER_LOSSLESS -> matchTier(tier, options)
                manifest == null -> pickedQuality()
                else -> pickedQuality()?.takeIf { it in options } ?: options.firstOrNull()
            }
            params[QUALITY_KEY] = chosen ?: tier
        }
        return params
    }

    private fun matchTier(tier: String, options: List<String>): String? {
        if (options.isEmpty()) return null
        options.firstOrNull { it.equals(tier, ignoreCase = true) }?.let { return it }
        val wanted = if (tier.equals(AddonStream.TIER_LOW, ignoreCase = true)) LOW_WORDS else HIGH_WORDS
        return options.firstOrNull { option -> wanted.any { it in option.lowercase(Locale.ROOT) } }
            ?: options.first()
    }

    // ── Transport ─────────────────────────────────────────────────────────

    /** `{base}/{segments…}?{params}`, with every part properly encoded. */
    private fun endpoint(segments: List<String>, params: Map<String, String>): String {
        val base = baseUrl.toHttpUrlOrNull() ?: throw AddonException("That is not a usable address")
        val builder = base.newBuilder()
        segments.forEach(builder::addPathSegment)
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }

    /**
     * One GET, with the addon's own back-pressure honoured. A 429 is waited
     * out (`Retry-After` believed when sent) rather than surfaced; a 404 is
     * a miss (`AddonNotFound`); a 5xx is transient (`AddonUnavailable`); a
     * `401` asking for BitChord verification is refused with a clear message.
     */
    private suspend fun fetchJson(url: String): String = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            (quietUntilMs - System.currentTimeMillis()).takeIf { it > 0 }?.let { delay(it) }
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .build()
            val outcome = try {
                http.newCall(request).execute().use { response ->
                    when {
                        response.isSuccessful ->
                            return@withContext readBoundedBody(response.body)
                                .takeIf { it.isNotBlank() }
                                ?: throw AddonException("Empty response")
                        response.code == 401 &&
                            response.header("WWW-Authenticate")
                                ?.trimStart()?.startsWith("BitChord", ignoreCase = true) == true ->
                            throw AddonException(AUTH_REQUIRED_MESSAGE)
                        response.code == 404 -> throw AddonNotFound()
                        response.code >= 500 -> throw AddonUnavailable("HTTP ${response.code}")
                        response.code == 429 -> {
                            if (attempt >= MAX_RETRIES) {
                                throw AddonUnavailable("This addon is rate limiting SONORA")
                            }
                            retryAfterMs(response.header("Retry-After"), attempt)
                        }
                        else -> throw AddonException("HTTP ${response.code}")
                    }
                }
            } catch (e: AddonException) {
                throw e
            } catch (e: AddonNotFound) {
                throw e
            } catch (e: AddonUnavailable) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw AddonUnavailable(e.message ?: "Addon unreachable")
            }
            quietUntilMs = System.currentTimeMillis() + outcome
            attempt++
        }
        @Suppress("UNREACHABLE_CODE")
        throw AddonException("unreachable")
    }

    /**
     * Reads a response with a hard size cap: an addon is user-configured and
     * untrusted, so a multi-GB body must not OOM the app.
     */
    private fun readBoundedBody(body: okhttp3.ResponseBody): String {
        if (body.contentLength() > MAX_RESPONSE_BYTES) throw AddonException("Addon response too large")
        val source = body.source()
        val buffer = okio.Buffer()
        var total = 0L
        while (true) {
            val read = source.read(buffer, 16 * 1024L)
            if (read == -1L) break
            total += read
            if (total > MAX_RESPONSE_BYTES) throw AddonException("Addon response too large")
        }
        return buffer.readString(Charsets.UTF_8)
    }

    private fun retryAfterMs(header: String?, attempt: Int): Long {
        val stated = header?.trim()?.toDoubleOrNull()?.times(1000)?.toLong()
        return (stated ?: (BACKOFF_BASE_MS shl attempt)).coerceIn(BACKOFF_BASE_MS, BACKOFF_CAP_MS)
    }

    fun clearCache() {
        cachedManifest = null
        manifestFetchedAtMs = 0L
        quietUntilMs = 0L
    }

    companion object {
        private const val TAG = "SonoraAddon"

        const val QUALITY_KEY = "quality"

        const val AUTH_REQUIRED_MESSAGE =
            "This addon requires BitChord verification, which SONORA cannot provide. " +
                "Use an addon without bitchordAuth, or Qobuz in SONORA."

        private const val MANIFEST_SUFFIX = "/manifest.json"
        private const val MANIFEST_TTL_MS = 10 * 60 * 1000L
        private const val MAX_RETRIES = 2
        private const val BACKOFF_BASE_MS = 500L
        private const val BACKOFF_CAP_MS = 8_000L
        private const val PROBE_QUERY = "music"
        /** Cap for any addon HTTP body (manifest, search, stream): 4 MiB. */
        private const val MAX_RESPONSE_BYTES = 4L shl 20

        private val HIGH_WORDS = listOf("high", "320", "normal", "standard")
        private val LOW_WORDS = listOf("low", "96", "128", "min")

        private const val USER_AGENT = "SONORA-Addon/1.0"

        private val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .build()
        }

        /**
         * A base URL from whatever was pasted. Both `https://host/` and
         * `https://host/manifest.json` are accepted; any `.json` filename is
         * stripped. A token-bearing URL is left intact apart from that
         * filename, since the token is in the path.
         */
        fun normalizeBase(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            val lastSegment = trimmed.substringAfterLast('/', "")
            return if (lastSegment.endsWith(".json", ignoreCase = true) && trimmed.contains("://")) {
                trimmed.dropLast(lastSegment.length).trimEnd('/')
            } else {
                trimmed
            }
        }

        fun manifestUrl(base: String): String = "$base$MANIFEST_SUFFIX"

        /** An addon URL with its path hidden, for display/logging (the path may carry a token). */
        fun redact(url: String): String =
            url.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}/***" } ?: "***"

        internal fun hostOf(url: String): String =
            url.toHttpUrlOrNull()?.host ?: url
    }
}
